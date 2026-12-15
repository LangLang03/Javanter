package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.statement.ReturnStatement;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.exception.*;
import cn.langlang.javanter.runtime.model.*;
import java.util.ArrayList;
import java.util.List;

/** Shared call protocol for script bodies, constructors, reflection and host callbacks. */
final class MethodCalls {
    private final Interpreter engine;
    private final ThreadLocal<List<Frame>> frames = ThreadLocal.withInitial(ArrayList::new);

    MethodCalls(Interpreter engine) {
        this.engine = engine;
    }

    // Track the active statement without allocating a new stack element on every step.
    private static final class Frame {
        final ScriptMethod method;
        String snippet;
        Environment locals;
        Frame(String file, Environment locals) {
            this.method = null;
            this.snippet = file;
            this.locals = locals;
        }
        int line;

        Frame(ScriptMethod method) {
            this.method = method;
            line = method.getBody() == null ? 0 : method.getBody().getLine();
        }

        InterpreterStackTraceElement snapshot() {
            if (method == null) return new InterpreterStackTraceElement("", "<snippet>", snippet, line);
            ScriptClass owner = method.getDeclaringClass();
            return new InterpreterStackTraceElement(owner == null ? "Unknown" : owner.getQualifiedName(),
                    method.getName(), owner == null ? null : owner.sourceName(), line);
        }
    }

    <T> T snippet(String file, Environment locals, java.util.function.Supplier<T> work) {
        frames.get().add(new Frame(file, locals));
        try { return engine.inScope(locals, work); }
        finally { pop(); }
    }

    void before(cn.langlang.javanter.debug.Debugger debugger, cn.langlang.javanter.ast.statement.Statement statement) {
        var stack = frames.get();
        var current = stack.isEmpty() ? null : stack.get(stack.size()-1);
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
        stack.remove(stack.size() - 1);
        if (stack.isEmpty()) { frames.remove(); engine.finishedDebugRun(); }
    }

    InterpreterException failure(String message, Throwable cause) {
        var error = new InterpreterException(message, cause);
        frames.get().forEach(frame -> error.addStackTraceElement(frame.snapshot()));
        return error;
    }

    Object invoke(Object target, ScriptMethod method, List<Object> args, int firstStatement) {
        var body = method.getBody();
        var frame = new Frame(method);
        frames.get().add(frame);
        try {
            var nativeMethod = method.getNativeImplementation();
            if (nativeMethod != null) {
                return nativeMethod.apply(method.isStatic() ? null : target, args.toArray());
            }
            if (target != null && !(target instanceof RuntimeObject)) {
                throw new IllegalArgumentException("Invalid receiver for " + method.getName());
            }
            if (body == null) return null;
            Environment locals = bind((RuntimeObject) target, method, args);
            frame.locals = locals;
            return engine.inScope(locals, () -> {
                var statements = body.getStatements();
                for (int i = firstStatement; i < statements.size(); i++) {
                    var statement = statements.get(i);
                    if (statement.getToken() != null) frame.line = statement.getLine();
                    // A direct return has no enclosing script blocks or finally clauses to unwind.
                    if (!engine.debugging() && statement instanceof ReturnStatement result) {
                        return result.getExpression() == null ? null : engine.evaluateExpression(result.getExpression());
                    }
                    engine.executeStatement(statement);
                }
                return null;
            });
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

    // Lexical parent is the declaring source. A caller's locals are never visible here.
    Environment bind(RuntimeObject target, ScriptMethod method, List<Object> args) {
        var owner = method.getDeclaringClass();
        Environment locals = engine.scopeOf(owner).push();
        locals.setCurrentClass(owner);
        locals.setThisObject(target);
        if (target != null && !target.getCapturedVariables().isEmpty()) {
            target.getCapturedVariables().forEach(locals::defineVariable);
        }
        var params = method.getParameters();
        boolean varargs = method.isVarArgs() && !params.isEmpty();
        int fixed = params.size() - (varargs ? 1 : 0);
        for (int i = 0; i < Math.min(fixed, args.size()); i++) {
            ParameterDeclaration param = params.get(i);
            var type = param.getType();
            locals.defineVariable(param.getName(), args.get(i),
                    type == null || type.getArrayDimensions() > 0 ? null : type.getName());
        }
        if (varargs) {
            var param = params.get(fixed);
            locals.defineVariable(param.getName(), TypeConverter.packVarArgs(param.getType(), args, fixed));
        }
        return locals;
    }
}
