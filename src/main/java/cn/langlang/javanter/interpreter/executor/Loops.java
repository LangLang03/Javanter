package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.exception.BreakException;
import cn.langlang.javanter.runtime.exception.ContinueException;
import java.lang.reflect.Array;
import java.util.Map;
import java.util.Objects;

/** Labels are arguments on the Java stack, including across nested loops and callbacks. */
record Loops(Interpreter engine) {
    Object run(Statement loop, String label) {
        if (loop instanceof WhileStatement node) {
            while (engine.toBoolean(engine.evaluateExpression(node.getCondition()))) {
                if (!iteration(node.getBody(), label)) break;
            }
        } else if (loop instanceof DoStatement node) {
            do {
                if (!iteration(node.getBody(), label)) break;
            } while (engine.toBoolean(engine.evaluateExpression(node.getCondition())));
        } else if (loop instanceof ForStatement node) {
            engine.inScope(engine.getCurrentEnv().push(), () -> {
                node.getInits().forEach(engine::executeStatement);
                while (node.getCondition() == null || engine.toBoolean(engine.evaluateExpression(node.getCondition()))) {
                    if (!iteration(node.getBody(), label)) break;
                    node.getUpdates().forEach(engine::evaluateExpression);
                }
                return null;
            });
        } else if (loop instanceof ForEachStatement node) {
            each(node, label);
        } else {
            return engine.executeStatement(loop);
        }
        return null;
    }

    private void each(ForEachStatement node, String label) {
        Object source = Objects.requireNonNull(engine.evaluateExpression(node.getIterable()), "Cannot iterate over null");
        if (source instanceof Iterable<?> values) {
            for (Object value : values) if (!element(node, label, value)) break;
        } else if (source.getClass().isArray()) {
            int size = Array.getLength(source);
            for (int i = 0; i < size; i++) if (!element(node, label, Array.get(source, i))) break;
        } else if (source instanceof Map) {
            throw new IllegalArgumentException("Cannot iterate over a Map directly; use entrySet(), keySet() or values()");
        } else {
            throw new IllegalArgumentException("Cannot iterate over " + source.getClass().getName());
        }
    }

    private boolean element(ForEachStatement node, String label, Object value) {
        var locals = engine.getCurrentEnv().push();
        var type = node.getVariable().getType();
        String name = node.getVariable().getDeclarators().get(0).getName();
        locals.defineVariable(name, value, type == null || type.getArrayDimensions() > 0 ? null : type.getName());
        return engine.inScope(locals, () -> iteration(node.getBody(), label));
    }

    private boolean iteration(Statement body, String label) {
        try {
            engine.executeStatement(body);
        } catch (BreakException jump) {
            if (jump.getLabel() != null && !jump.getLabel().equals(label)) throw jump;
            return false;
        } catch (ContinueException jump) {
            if (jump.getLabel() != null && !jump.getLabel().equals(label)) throw jump;
        }
        return true;
    }
}
