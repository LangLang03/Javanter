package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.exception.*;
import cn.langlang.javanter.runtime.model.*;
import java.util.ArrayList;
import java.util.List;

/** Shared call protocol for script bodies, constructors, reflection and host callbacks. */
final class MethodCalls {
    private final Interpreter engine;
    private final ThreadLocal<List<InterpreterStackTraceElement>> frames = ThreadLocal.withInitial(ArrayList::new);

    MethodCalls(Interpreter engine) {
        this.engine = engine;
    }

    private void push(String type, String method, String file, int line) {
        frames.get().add(new InterpreterStackTraceElement(type, method, file, line));
    }

    private void pop() {
        var stack = frames.get();
        stack.remove(stack.size() - 1);
        if (stack.isEmpty()) frames.remove();
    }

    InterpreterException failure(String message, Throwable cause) {
        var error = new InterpreterException(message, cause);
        frames.get().forEach(error::addStackTraceElement);
        return error;
    }

    Object invoke(Object target, ScriptMethod method, List<Object> args, int firstStatement) {
        ScriptClass owner = method.getDeclaringClass();
        var body = method.getBody();
        push(owner == null ? "Unknown" : owner.getQualifiedName(), method.getName(),
                owner == null ? null : owner.sourceName(), body == null ? 0 : body.getLine());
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
            return engine.inScope(locals, () -> {
                var statements = body.getStatements();
                for (int i = firstStatement; i < statements.size(); i++) engine.executeStatement(statements.get(i));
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
        if (target != null) target.getCapturedVariables().forEach(locals::defineVariable);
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
