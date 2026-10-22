package cn.langlang.javanter.runtime.nativesupport;

import java.util.*;
import java.util.function.*;

public class ConstructorRegistry {
    private final Map<String, Function<List<Object>, Object>> constructorRegistry = new HashMap<>();

    public void register(String typeName, Function<List<Object>, Object> constructor) {
        constructorRegistry.put(typeName, constructor);
        String simpleName = typeName.substring(typeName.lastIndexOf('.') + 1);
        if (!simpleName.equals(typeName)) {
            constructorRegistry.put(simpleName, constructor);
        }
    }

    public Function<List<Object>, Object> getConstructor(String typeName) {
        return constructorRegistry.get(typeName);
    }
}
