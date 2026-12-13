package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.runtime.ExecutionContext;
import java.util.List;

/** A closure bound to its defining engine, including when called from a host thread. */
@FunctionalInterface
public interface ScriptFunction extends Callable {
    Object invoke(List<Object> arguments);

    @Override
    default Object call(ExecutionContext context, Object target, List<Object> arguments) {
        return invoke(arguments);
    }
}
