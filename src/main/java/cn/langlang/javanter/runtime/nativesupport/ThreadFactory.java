package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.ScriptFunction;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import java.util.List;

/** A script thread inherits its declaring type. Locals travel via the closure only. */
final class ThreadFactory {
    private final ExecutionEngine engine;

    ThreadFactory(ExecutionEngine engine) {
        this.engine = engine;
    }

    Thread create(List<Object> args) {
        if (args.isEmpty()) return new Thread();
        Object target = args.get(0);
        if (target instanceof Runnable runnable) return new Thread(runnable);
        Runnable action = action(target);
        var owner = engine.getCurrentEnv().getCurrentClass();
        return new Thread(() -> {
            var scope = engine.getGlobalEnv().push();
            scope.setCurrentClass(owner);
            engine.inScope(scope, () -> {
                action.run();
                return null;
            });
        });
    }

    private Runnable action(Object target) {
        if (target instanceof ScriptFunction callback) return () -> callback.invoke(List.of());
        if (target instanceof RuntimeObject object) return () -> object.invokeMethod("run");
        throw new IllegalArgumentException("Expected a runnable thread target");
    }
}
