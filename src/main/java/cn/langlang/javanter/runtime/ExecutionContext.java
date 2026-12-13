package cn.langlang.javanter.runtime;

import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.statement.Statement;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.List;
import java.util.function.Supplier;

public interface ExecutionContext {
    Environment getCurrentEnv();
    Environment getGlobalEnv();

    /** Restores the caller's scope even when the operation throws or transfers control. */
    <T> T inScope(Environment scope, Supplier<T> work);

    ScriptClass resolveClass(Type type);
    Object invokeMethod(Object target, ScriptMethod method, List<Object> args);
    Object evaluateExpression(Expression expr);
    Object executeStatement(Statement stmt);
    InterpreterException createException(String message);
    InterpreterException createException(String message, Throwable cause);
}
