package cn.langlang.javanter.api;

import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.runtime.environment.Environment;
import java.util.Objects;

/** Optional binding policy for one invocation. A read-only reference may still point to a mutable object. */
public record Input(Class<?> type, Object value, boolean readOnly) {
    public Input {
        Objects.requireNonNull(type, "type");
        if (type == void.class) throw new IllegalArgumentException("void is not an input type");
    }

    public static Input typed(Class<?> type, Object value) { return new Input(type, value, false); }
    public static Input constant(Object value) { return new Input(Object.class, value, true); }

    static void install(Environment scope, String name, Object value) {
        if (value instanceof Input input) {
            scope.define(name, input.value, input::convert, input.readOnly);
        } else {
            scope.defineVariable(name, value);
        }
    }

    private Object convert(Object next) {
        if (!type.isPrimitive()) return type.cast(next);
        if (next == null || (type == boolean.class ? !(next instanceof Boolean)
                : !(next instanceof Number || next instanceof Character))) {
            throw new IllegalArgumentException("Expected input of type " + type.getName());
        }
        return ValueConversions.coerce(next, type.getName());
    }
}
