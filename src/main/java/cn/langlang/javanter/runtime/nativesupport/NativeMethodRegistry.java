package cn.langlang.javanter.runtime.nativesupport;

import java.util.*;

/** Built once per engine. Class methods take precedence over inherited interface handlers. */
final class NativeMethodRegistry {
    private final Map<Class<?>, Map<String, MethodHandler>> methods = new HashMap<>();

    @FunctionalInterface
    interface MethodHandler {
        Object invoke(Object target, String methodName, List<Object> args);
    }

    void registerMethod(Class<?> type, String name, MethodHandler handler) {
        methods.computeIfAbsent(type, ignored -> new HashMap<>()).put(name, handler);
    }

    MethodHandler find(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            var handler = methods.getOrDefault(current, Map.of()).get(name);
            if (handler != null) return handler;
        }
        return findInterface(type, name, new HashSet<>());
    }

    private MethodHandler findInterface(Class<?> type, String name, Set<Class<?>> visited) {
        if (type == null) return null;
        for (var iface : type.getInterfaces()) {
            if (!visited.add(iface)) continue;
            var handler = methods.getOrDefault(iface, Map.of()).get(name);
            if (handler == null) handler = findInterface(iface, name, visited);
            if (handler != null) return handler;
        }
        return findInterface(type.getSuperclass(), name, visited);
    }
}
