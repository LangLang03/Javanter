package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.MethodReferenceExpression;
import cn.langlang.javanter.runtime.ExecutionContext;
import cn.langlang.javanter.runtime.environment.Environment;
import java.util.List;

public class MethodReferenceObject implements Callable {
    private final MethodReferenceExpression methodRef;
    private final Environment closureEnv;

    public MethodReferenceObject(MethodReferenceExpression methodRef, Environment closureEnv) {
        this.methodRef = methodRef;
        this.closureEnv = closureEnv;
    }

    public MethodReferenceExpression getMethodRef() { return methodRef; }
    public Environment getClosureEnv() { return closureEnv; }

    @Override
    public Object call(ExecutionContext context, Object target, List<Object> arguments) {
        // One implementation only: delegate to the execution engine (which routes to
        // the standard-library lambda support). A second copy of the dispatch logic
        // used to live here and had already drifted (host constructor references
        // returned null).
        if (!(context instanceof cn.langlang.javanter.runtime.ExecutionEngine)) {
            throw new RuntimeException("Method reference invoked outside an execution engine");
        }
        return ((cn.langlang.javanter.runtime.ExecutionEngine) context)
                .invokeMethodReference(methodRef, arguments);
    }
}
