package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.statement.IfStatement;
import cn.langlang.javanter.ast.statement.ReturnStatement;
import cn.langlang.javanter.ast.statement.Statement;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.exception.*;
import cn.langlang.javanter.runtime.model.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Shared call protocol for script bodies, constructors, reflection and host callbacks. */
final class MethodCalls {
    private final Interpreter engine;
    private final ThreadLocal<CallStack> frames = ThreadLocal.withInitial(CallStack::new);
    private final ConcurrentHashMap<ScriptMethod, FastMethod> fastMethods = new ConcurrentHashMap<>();

    MethodCalls(Interpreter engine) {
        this.engine = engine;
    }

    // Track the active statement without allocating a new stack element on every step.
    private static final class Frame {
        ScriptMethod method;
        String snippet;
        Environment locals;
        int line;

        void resetMethod(ScriptMethod method) {
            this.method = method;
            this.snippet = null;
            this.locals = null;
            this.line = method.getBody() == null ? 0 : method.getBody().getLine();
        }

        void resetSnippet(String file, Environment locals) {
            this.method = null;
            this.snippet = file;
            this.locals = locals;
            this.line = 0;
        }

        void clear() {
            method = null;
            snippet = null;
            locals = null;
            line = 0;
        }

        InterpreterStackTraceElement snapshot() {
            if (method == null) return new InterpreterStackTraceElement("", "<snippet>", snippet, line);
            ScriptClass owner = method.getDeclaringClass();
            return new InterpreterStackTraceElement(owner == null ? "Unknown" : owner.getQualifiedName(),
                    method.getName(), owner == null ? null : owner.sourceName(), line);
        }
    }

    /** A reusable per-thread call stack: recursive calls overwrite popped slots instead of allocating. */
    private static final class CallStack {
        private Frame[] slots = new Frame[16];
        private int size;
        Frame current() { return slots[size - 1]; }
        int size() { return size; }
        Frame get(int index) { return slots[index]; }

        private Frame slot() {
            if (size == slots.length) slots = Arrays.copyOf(slots, slots.length * 2);
            Frame frame = slots[size];
            if (frame == null) {
                frame = new Frame();
                slots[size] = frame;
            }
            return frame;
        }

        Frame pushMethod(ScriptMethod method) {
            Frame frame = slot();
            frame.resetMethod(method);
            size++;
            return frame;
        }

        Frame pushSnippet(String file, Environment locals) {
            Frame frame = slot();
            frame.resetSnippet(file, locals);
            size++;
            return frame;
        }

        void pop() {
            slots[--size].clear();
        }
    }

    <T> T snippet(String file, Environment locals, java.util.function.Supplier<T> work) {
        frames.get().pushSnippet(file, locals);
        try { return engine.inScope(locals, work); }
        finally { pop(); }
    }

    void before(cn.langlang.javanter.debug.Debugger debugger, cn.langlang.javanter.ast.statement.Statement statement) {
        var stack = frames.get();
        var current = stack.size() == 0 ? null : stack.current();
        if (current != null) current.line = statement.getLine();
        var scope = engine.getCurrentEnv();
        var owner = scope.getCurrentClass();
        String file = current != null && current.method == null ? current.snippet :
                owner == null ? "<input>" : owner.sourceName();
        debugger.statement(file, statement.getLine(), statement.getColumn(), stack.size(),
                () -> scope.debugLocals(current == null ? null : current.locals), () -> {
                    var result = new ArrayList<InterpreterStackTraceElement>();
                    for (int i=stack.size()-1; i>=0; i--) result.add(stack.get(i).snapshot());
                    return result;
                });
    }

    private void pop() {
        var stack = frames.get();
        stack.pop();
        if (stack.size() == 0) { frames.remove(); engine.finishedDebugRun(); }
    }

    InterpreterException failure(String message, Throwable cause) {
        var error = new InterpreterException(message, cause);
        var stack = frames.get();
        for (int i = 0; i < stack.size(); i++) error.addStackTraceElement(stack.get(i).snapshot());
        return error;
    }

    Object invoke(Object target, ScriptMethod method, List<Object> args, int firstStatement) {
        return invoke(target, method, args, null, false, firstStatement);
    }

    Object invokeUnary(Object target, ScriptMethod method, Object arg) {
        return invoke(target, method, null, arg, true, 0);
    }

    private Object invoke(Object target, ScriptMethod method, List<Object> args, Object singleArg,
                          boolean unary, int firstStatement) {
        var body = method.getBody();
        var frame = frames.get().pushMethod(method);
        try {
            var nativeMethod = method.getNativeImplementation();
            if (nativeMethod != null) {
                return nativeMethod.apply(method.isStatic() ? null : target,
                        unary ? new Object[]{singleArg} : args.toArray());
            }
            if (target != null && !(target instanceof RuntimeObject)) {
                throw new IllegalArgumentException("Invalid receiver for " + method.getName());
            }
            if (body == null) return null;
            if (!engine.debugging() && target == null) {
                FastMethod fast = fastMethod(method);
                if (fast != null) {
                    int count = fast.arity;
                    if (unary && count == 1) {
                        long a0 = fastArgument(singleArg, fast.longParameter(0));
                        return boxFastResult(fast.longReturn(), fast.invoke(a0, 0, 0, 0));
                    }
                    if (!unary && args != null && args.size() == count) {
                        long a0 = count > 0 ? fastArgument(args.get(0), fast.longParameter(0)) : 0;
                        long a1 = count > 1 ? fastArgument(args.get(1), fast.longParameter(1)) : 0;
                        long a2 = count > 2 ? fastArgument(args.get(2), fast.longParameter(2)) : 0;
                        long a3 = count > 3 ? fastArgument(args.get(3), fast.longParameter(3)) : 0;
                        return boxFastResult(fast.longReturn(), fast.invoke(a0, a1, a2, a3));
                    }
                }
            }
            Environment locals = unary ? bindOne((RuntimeObject) target, method, singleArg)
                    : bind((RuntimeObject) target, method, args);
            frame.locals = locals;
            Environment previous = engine.enterScope(locals);
            try {
                var statements = body.getStatements();
                for (int i = firstStatement; i < statements.size(); i++) {
                    var statement = statements.get(i);
                    if (statement.getToken() != null) frame.line = statement.getLine();
                    if (!engine.debugging()) {
                        // A direct return has no enclosing script blocks or finally clauses to unwind.
                        if (statement instanceof ReturnStatement result) {
                            return result.getExpression() == null ? null : engine.evaluateExpression(result.getExpression());
                        }
                        // Avoid constructing a ReturnException for the common guard-clause shape.
                        if (statement instanceof IfStatement branch
                                && branch.getThenStatement() instanceof ReturnStatement
                                && (branch.getElseStatement() == null || branch.getElseStatement() instanceof ReturnStatement)) {
                            Statement chosen = engine.toBoolean(engine.evaluateExpression(branch.getCondition()))
                                    ? branch.getThenStatement() : branch.getElseStatement();
                            if (chosen == null) continue;
                            ReturnStatement result = (ReturnStatement) chosen;
                            return result.getExpression() == null ? null : engine.evaluateExpression(result.getExpression());
                        }
                    }
                    engine.executeStatement(statement);
                }
                return null;
            } finally {
                engine.exitScope(previous);
            }
        } catch (ReturnException returned) {
            return returned.getValue();
        } catch (ControlFlow invalid) {
            throw failure(invalid.invalidTransfer(), null);
        } catch (InterpreterException error) {
            throw error;
        } catch (RuntimeException error) {
            throw failure(error.getMessage(), error);
        } finally {
            pop();
        }
    }

    private static long fastArgument(Object value, boolean wide) {
        if (wide) return ValueConversions.toLong(value);
        return (long) ValueConversions.toInt(value);
    }

    private static Object boxFastResult(boolean wide, long value) {
        if (wide) return Long.valueOf(value);
        return Integer.valueOf((int) value);
    }

    private FastMethod fastMethod(ScriptMethod method) {
        FastMethod cached = fastMethods.get(method);
        if (cached != null) return cached == FastMethodCompiler.DISABLED ? null : cached;
        synchronized (fastMethods) {
            cached = fastMethods.get(method);
            if (cached == null) {
                FastMethod compiled = FastMethodCompiler.compile(method);
                cached = compiled == null ? FastMethodCompiler.DISABLED : compiled;
                fastMethods.put(method, cached);
            }
            return cached == FastMethodCompiler.DISABLED ? null : cached;
        }
    }

    private Environment newLocals(RuntimeObject target, ScriptMethod method) {
        var owner = method.getDeclaringClass();
        Environment locals = engine.scopeOf(owner).push();
        locals.setCurrentClass(owner);
        locals.setThisObject(target);
        if (target != null && !target.getCapturedVariables().isEmpty()) {
            target.getCapturedVariables().forEach(locals::defineVariable);
        }
        return locals;
    }

    private static void defineParameter(Environment locals, ParameterDeclaration param, Object value) {
        var type = param.getType();
        locals.defineVariable(param.getName(), value,
                type == null || type.getArrayDimensions() > 0 ? null : type.getName());
    }

    private static void bindParameters(Environment locals, ScriptMethod method, List<Object> args) {
        var params = method.getParameters();
        boolean varargs = method.isVarArgs() && !params.isEmpty();
        int fixed = params.size() - (varargs ? 1 : 0);
        for (int i = 0; i < Math.min(fixed, args.size()); i++) {
            defineParameter(locals, params.get(i), args.get(i));
        }
        if (varargs) {
            var param = params.get(fixed);
            locals.defineVariable(param.getName(), TypeConverter.packVarArgs(param.getType(), args, fixed));
        }
    }

    // Lexical parent is the declaring source. A caller's locals are never visible here.
    Environment bind(RuntimeObject target, ScriptMethod method, List<Object> args) {
        Environment locals = newLocals(target, method);
        bindParameters(locals, method, args);
        return locals;
    }

    /** Unary script calls avoid allocating an argument list on the recursive hot path. */
    Environment bindOne(RuntimeObject target, ScriptMethod method, Object arg) {
        Environment locals = newLocals(target, method);
        var params = method.getParameters();
        if (!method.isVarArgs() && params.size() == 1) {
            defineParameter(locals, params.get(0), arg);
        } else {
            bindParameters(locals, method, Collections.singletonList(arg));
        }
        return locals;
    }
}
