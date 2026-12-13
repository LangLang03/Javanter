package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.expression.MethodInvocationExpression;
import cn.langlang.javanter.ast.statement.ExpressionStatement;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Constructor selection and delegation for new, host API and reflected construction. */
final class Construction {
    private final Interpreter engine;
    private final MethodCalls calls;

    Construction(Interpreter engine, MethodCalls calls) {
        this.engine = engine;
        this.calls = calls;
    }

    static ScriptMethod select(ScriptClass type, List<Object> args) {
        ScriptMethod best = null;
        int bestScore = -1;
        for (var candidate : type.getConstructors()) {
            int score = type.matchScore(candidate, args);
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    RuntimeObject create(ScriptClass type, List<Object> args) {
        engine.initializeClass(type);
        var object = new RuntimeObject(type);
        construct(type, object, args, new HashSet<>());
        return object;
    }

    private void construct(ScriptClass type, RuntimeObject object, List<Object> args, Set<ScriptMethod> chain) {
        if (type == null) return;
        ScriptMethod constructor = select(type, args);
        if (constructor == null && (!type.getConstructors().isEmpty() || !args.isEmpty())) {
            throw new IllegalArgumentException("No matching constructor for " + type.getQualifiedName());
        }
        if (constructor != null && !chain.add(constructor)) {
            throw new IllegalArgumentException("Recursive constructor invocation in " + type.getQualifiedName());
        }
        var explicit = delegation(constructor);
        List<Object> forwarded = explicit == null ? List.of() : engine.inScope(calls.bind(object, constructor, args),
                () -> explicit.getArguments().stream().map(engine::evaluateExpression).toList());
        if (explicit != null && explicit.getMethodName().equals("this")) {
            construct(type, object, forwarded, chain);
        } else {
            construct(type.getSuperClass(), object, forwarded, chain);
            engine.initializeInstanceMembers(type, object);
        }
        if (constructor != null) calls.invoke(object, constructor, args, explicit == null ? 0 : 1);
    }

    private static MethodInvocationExpression delegation(ScriptMethod constructor) {
        if (constructor == null || constructor.getBody() == null) return null;
        var body = constructor.getBody().getStatements();
        if (body.isEmpty() || !(body.get(0) instanceof ExpressionStatement statement)
                || !(statement.getExpression() instanceof MethodInvocationExpression call)) return null;
        return switch (call.getMethodName()) {
            case "super", "this" -> call;
            default -> null;
        };
    }
}
