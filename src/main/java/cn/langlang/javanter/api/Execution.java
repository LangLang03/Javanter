package cn.langlang.javanter.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** A snippet's explicit return value and shallow snapshot of its outermost locals, including nulls. */
public record Execution(Object value, Map<String, Object> variables) {
    public Execution {
        variables = Collections.unmodifiableMap(new LinkedHashMap<>(variables));
    }

    public <T> T variable(String name, Class<T> type) {
        if (!variables.containsKey(name)) throw new IllegalArgumentException("Unknown variable: " + name);
        return type.cast(variables.get(name));
    }
}
