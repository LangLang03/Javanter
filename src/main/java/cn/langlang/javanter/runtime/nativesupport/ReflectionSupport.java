package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.TypeMatcher;
import java.util.ArrayList;
import java.util.List;

/** Small shared helpers for the host-reflection dispatchers. */
final class ReflectionSupport {
    private ReflectionSupport() {}

    static Class<? extends java.lang.annotation.Annotation> annotationClass(Object value) {
        if (value instanceof Class<?> type && type.isAnnotation()) {
            return type.asSubclass(java.lang.annotation.Annotation.class);
        }
        throw new IllegalArgumentException("Expected an annotation Class argument, got: " + value);
    }

    static Class<?>[] extractParamTypes(List<Object> args, int startIndex) {
        if (args.size() <= startIndex) {
            return new Class<?>[0];
        }
        List<Class<?>> types = new ArrayList<>();
        for (int i = startIndex; i < args.size(); i++) {
            Object arg = args.get(i);
            if (arg instanceof Class) {
                types.add((Class<?>) arg);
            }
        }
        return types.toArray(new Class<?>[0]);
    }
    /** Converts a list of reflection values into an array (empty for null). */
    static Object[] arrayOf(List<?> values) {
        return values != null ? values.toArray() : new Object[0];
    }

    /** Resolves a declared script type to its reflection value (Class/ScriptClass). */
    static Object resolveTypeValue(ExecutionEngine interpreter,
                                   cn.langlang.javanter.ast.type.Type type) {
        if (type == null) {
            return null;
        }
        String name = type.getName();
        int dimensions = type.getArrayDimensions();
        Class<?> primitive = TypeConstants.getPrimitiveClass(name);
        if (primitive != null) {
            return dimensions == 0 ? primitive
                    : java.lang.reflect.Array.newInstance(primitive, new int[dimensions]).getClass();
        }
        ScriptClass scriptClass = interpreter.getCurrentEnv().getClass(name);
        if (scriptClass != null) {
            return scriptClass;
        }
        Class<?> hostClass = TypeMatcher.resolveHostClass(name);
        if (hostClass == null) {
            hostClass = Object.class;
        }
        if (dimensions == 0) {
            return hostClass;
        }
        return java.lang.reflect.Array.newInstance(hostClass, new int[dimensions]).getClass();
    }

    /** Resolves several declared script types. */
    static List<Object> resolveTypeValues(ExecutionEngine interpreter,
                                          List<cn.langlang.javanter.ast.type.Type> types) {
        List<Object> values = new ArrayList<>();
        if (types == null) {
            return values;
        }
        for (cn.langlang.javanter.ast.type.Type type : types) {
            values.add(resolveTypeValue(interpreter, type));
        }
        return values;
    }

    /**
     * Java binary name of a script class ({@code pkg.Outer$Inner$Deep}). Script classes
     * store nested types with dots in their qualified name; reflection exposes the
     * JVM-style binary name so {@code Class.getName()}/{@code forName} round-trip.
     */
    static String binaryName(cn.langlang.javanter.runtime.model.ScriptClass scriptClass) {
        List<String> simpleNames = new ArrayList<>();
        ScriptClass current = scriptClass;
        while (current != null) {
            simpleNames.add(0, current.getName());
            current = current.getEnclosingClass();
        }
        ScriptClass topLevel = scriptClass;
        while (topLevel.getEnclosingClass() != null) {
            topLevel = topLevel.getEnclosingClass();
        }
        String qualified = topLevel.getQualifiedName();
        String topName = topLevel.getName();
        String packagePrefix = qualified.endsWith("." + topName)
                ? qualified.substring(0, qualified.length() - topName.length() - 1)
                : "";
        StringBuilder name = new StringBuilder();
        if (!packagePrefix.isEmpty()) {
            name.append(packagePrefix).append('.');
        }
        for (int i = 0; i < simpleNames.size(); i++) {
            if (i > 0) {
                name.append('$');
            }
            name.append(simpleNames.get(i));
        }
        return name.toString();
    }

    /** Name as accepted by {@code Class.forName} (binary name). */
    static String canonicalName(cn.langlang.javanter.runtime.model.ScriptClass scriptClass) {
        return scriptClass.getQualifiedName();
    }

}
