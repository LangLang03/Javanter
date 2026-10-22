package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.environment.Environment;

/**
 * The single implementation of "does this value have this type?" used by method
 * resolution, {@code instanceof}/cast handling and script class checks.
 *
 * <p>Type judgement used to be duplicated in {@code ScriptClass},
 * {@code ExpressionEvaluator}, {@code TypeRegistry} and {@code ExceptionMatcher} with
 * subtly different rules. These helpers centralise the host-type part of that logic:
 * primitive/wrapper naming, host class hierarchies and script-class lookup.</p>
 */
public final class TypeMatcher {
    private TypeMatcher() {}

    public static boolean isPrimitiveType(String typeName) {
        return TypeConstants.isPrimitiveType(typeName);
    }

    public static boolean isWrapperType(String typeName) {
        return TypeConstants.isWrapperType(typeName);
    }

    public static Class<?> getWrapperClass(String typeName) {
        return TypeConstants.getWrapperClass(typeName);
    }

    /** Compares a host class against a source type name (simple or fully qualified). */
    public static boolean isClassNamed(Class<?> clazz, String typeName) {
        if (clazz == null || typeName == null) {
            return false;
        }
        return clazz.getSimpleName().equals(typeName) || clazz.getName().equals(typeName);
    }

    /**
     * Walks the host class hierarchy (superclasses and interfaces) looking for a type
     * whose simple/qualified name matches the script-side type name.
     */
    public static boolean isHostTypeMatch(Class<?> valueClass, String typeName) {
        if (valueClass == null || typeName == null) {
            return false;
        }
        if (isClassNamed(valueClass, typeName)) {
            return true;
        }
        for (Class<?> iface : valueClass.getInterfaces()) {
            if (isHostTypeMatch(iface, typeName)) {
                return true;
            }
        }
        return isHostTypeMatch(valueClass.getSuperclass(), typeName);
    }

    /**
     * Checks whether a host value class is assignable to a script type name.
     *
     * <p>Resolution order: exact/hierarchy name match, then a script class registered
     * in the environment, then the JVM class loader (qualified name, otherwise
     * {@code java.lang}).</p>
     */
    public static boolean isAssignableFrom(String typeName, Class<?> valueClass,
                                           Environment environment) {
        if (typeName == null || valueClass == null) {
            return false;
        }
        if (isClassNamed(valueClass, typeName)) {
            return true;
        }
        if (isHostTypeMatch(valueClass, typeName)) {
            return true;
        }
        if (environment != null) {
            ScriptClass scriptClass = environment.getClass(typeName);
            if (scriptClass != null && scriptClass.isInstance(valueClass)) {
                return true;
            }
        }
        try {
            Class<?> targetClass = Class.forName(hostClassName(typeName));
            return targetClass.isAssignableFrom(valueClass);
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** Resolves a source type name to a host class where possible. */
    public static Class<?> resolveHostClass(String typeName) {
        if (typeName == null) {
            return null;
        }
        try {
            return Class.forName(hostClassName(typeName));
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private static String hostClassName(String typeName) {
        return typeName.contains(".") ? typeName : "java.lang." + typeName;
    }
}
