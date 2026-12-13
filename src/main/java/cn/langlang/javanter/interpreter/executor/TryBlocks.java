package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.statement.TryStatement;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.ExceptionMatcher;
import cn.langlang.javanter.runtime.exception.ControlFlow;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import java.util.ArrayList;
import java.util.List;

/** Resource acquisition, body and reverse close form one protected region before catch/finally. */
record TryBlocks(Interpreter engine) {
    Object execute(TryStatement node) {
        try {
            return engine.inScope(engine.getCurrentEnv().push(), () -> protectedRegion(node));
        } catch (ControlFlow jump) {
            throw jump;
        } catch (Throwable failure) {
            for (var clause : node.getCatchClauses()) {
                boolean matches = clause.getExceptionTypes().stream().anyMatch(type ->
                        ExceptionMatcher.isCatchable(failure, type.getName(), engine.resolveClass(type)));
                if (!matches) continue;
                var locals = engine.getCurrentEnv().push();
                locals.defineVariable(clause.getExceptionName(), ExceptionMatcher.unwrap(failure));
                return engine.inScope(locals, () -> engine.executeStatement(clause.getBody()));
            }
            throw propagate(failure);
        } finally {
            if (node.getFinallyBlock() != null) engine.executeStatement(node.getFinallyBlock());
        }
    }

    private Object protectedRegion(TryStatement node) {
        List<Object> opened = new ArrayList<>();
        Throwable pending = null;
        try {
            for (var declaration : node.getResources()) {
                Object resource = engine.evaluateExpression(declaration.getExpression());
                opened.add(resource);
                engine.getCurrentEnv().defineVariable(declaration.getName(), resource);
            }
            engine.executeStatement(node.getTryBlock());
        } catch (Throwable failure) {
            pending = failure;
        }
        for (int i = opened.size() - 1; i >= 0; i--) {
            try {
                close(opened.get(i));
            } catch (Throwable failure) {
                if (pending == null || pending instanceof ControlFlow) {
                    pending = failure;
                } else {
                    Throwable primary = ExceptionMatcher.unwrap(pending);
                    Throwable suppressed = ExceptionMatcher.unwrap(failure);
                    if (primary != suppressed) primary.addSuppressed(suppressed);
                }
            }
        }
        if (pending != null) throw propagate(pending);
        return null;
    }

    private void close(Object resource) throws Exception {
        if (resource instanceof AutoCloseable host) host.close();
        else if (resource instanceof RuntimeObject script) script.invokeMethod("close");
        else if (resource != null) throw new IllegalArgumentException("Resource is not closeable");
    }

    private RuntimeException propagate(Throwable failure) {
        if (failure instanceof Error error) throw error;
        if (failure instanceof RuntimeException unchecked) return unchecked;
        return engine.createException(failure.getMessage(), failure);
    }
}
