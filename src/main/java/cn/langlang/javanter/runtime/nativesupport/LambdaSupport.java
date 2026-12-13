package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.Callable;
import cn.langlang.javanter.runtime.model.ScriptFunction;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.*;

/** Adapts one script callback to a host functional interface or an intersection of interfaces. */
final class LambdaSupport {
    private final ExecutionEngine engine;

    LambdaSupport(ExecutionEngine engine) { this.engine = engine; }

    BiFunction<Object, Class<?>, Object> argumentConverter() {
        return (value, type) -> convertFunctional(value, new Class<?>[]{type});
    }

    Object convertFunctional(Object value, Class<?>[] interfaces) {
        if (!(value instanceof ScriptFunction function) || interfaces.length == 0) return value;
        Class<?> primary = interfaces[0];
        if (interfaces.length == 1) {
            if (!isFunctional(primary)) return value;
            // Use exact types here. A Function is not necessarily a UnaryOperator.
            if (primary == Runnable.class) return (Runnable) () -> function.invoke(List.of());
            if (primary == Supplier.class) return (Supplier<?>) () -> function.invoke(List.of());
            if (primary == Function.class) return (Function<Object, Object>) x -> function.invoke(Collections.singletonList(x));
            if (primary == Consumer.class) return (Consumer<Object>) x -> function.invoke(Collections.singletonList(x));
            if (primary == Predicate.class) return (Predicate<Object>) x -> engine.toBoolean(function.invoke(Collections.singletonList(x)));
            if (primary == BiFunction.class) return (BiFunction<Object, Object, Object>) (a, b) -> function.invoke(Arrays.asList(a, b));
            if (primary == BiConsumer.class) return (BiConsumer<Object, Object>) (a, b) -> function.invoke(Arrays.asList(a, b));
        }
        return Proxy.newProxyInstance(primary.getClassLoader(), interfaces, (proxy, method, args) -> {
            if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "toString" -> "lambda";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.toString());
                };
            }
            return function.invoke(args == null ? List.of() : Arrays.asList(args));
        });
    }

    static boolean isFunctional(Class<?> type) {
        if (!type.isInterface()) return false;
        Method found = null;
        for (Method method : type.getMethods()) {
            if (!Modifier.isAbstract(method.getModifiers()) || isObjectMethod(method)) continue;
            if (found != null && (!method.getName().equals(found.getName())
                    || !Arrays.equals(method.getParameterTypes(), found.getParameterTypes()))) return false;
            found = method;
        }
        return found != null;
    }

    private static boolean isObjectMethod(Method method) {
        // Comparator, for example, redeclares Object.equals.
        try {
            Object.class.getMethod(method.getName(), method.getParameterTypes());
            return true;
        } catch (NoSuchMethodException ignored) {
            return false;
        }
    }

    /** All built-in collection and stream operations using this adapter take one argument. */
    @SuppressWarnings("unchecked")
    Object apply(Object callback, Object element) {
        if (callback instanceof Callable callable) return callable.call(engine, null, Collections.singletonList(element));
        if (callback instanceof Function<?, ?> f) return ((Function<Object, ?>) f).apply(element);
        if (callback instanceof Predicate<?> p) return ((Predicate<Object>) p).test(element);
        if (callback instanceof Consumer<?> c) {
            ((Consumer<Object>) c).accept(element);
            return null;
        }
        throw new IllegalArgumentException("Expected a unary callback");
    }
}
