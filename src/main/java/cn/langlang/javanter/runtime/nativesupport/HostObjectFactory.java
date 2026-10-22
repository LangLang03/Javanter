package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.TypeConverter;
import java.lang.reflect.*;
import java.util.*;

/**
 * Creates host Java objects through reflection (constructor resolution + argument
 * conversion). Extracted from the former {@code StandardLibrary} God Class.
 */
class HostObjectFactory {
    private final LambdaSupport lambdaSupport;

    HostObjectFactory(LambdaSupport lambdaSupport) {
        this.lambdaSupport = lambdaSupport;
    }

    Object createByReflection(String typeName, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
        Class<?> clazz = resolveHostClass(typeName);
        if (clazz == null) {
            throw new RuntimeException("Cannot find class: '" + typeName + "'");
        }

        Constructor<?> constructor = ReflectionInvoker.findBestConstructor(clazz, effectiveArgs);
        if (constructor != null) {
            return ReflectionInvoker.invokeConstructor(constructor, effectiveArgs, lambdaSupport.argumentConverter());
        }

        // Fall back to the legacy conversion path (supports lambda conversions) but
        // never hide a construction failure by returning null.
        Object[] argsArray = effectiveArgs.toArray();
        Throwable lastFailure = null;
        for (Constructor<?> candidate : clazz.getConstructors()) {
            if (candidate.getParameterCount() == effectiveArgs.size()) {
                try {
                    ReflectionInvoker.makeAccessibleQuietly(candidate);
                    return candidate.newInstance(convertArgsForConstructor(candidate, argsArray));
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw ReflectionInvoker.propagate(e.getCause());
                } catch (Exception e) {
                    lastFailure = e;
                }
            }
        }
        for (Constructor<?> candidate : clazz.getDeclaredConstructors()) {
            if (candidate.getParameterCount() == effectiveArgs.size()) {
                try {
                    ReflectionInvoker.makeAccessibleQuietly(candidate);
                    return candidate.newInstance(convertArgsForConstructor(candidate, argsArray));
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw ReflectionInvoker.propagate(e.getCause());
                } catch (Exception e) {
                    lastFailure = e;
                }
            }
        }

        throw new RuntimeException("No matching constructor for class '" + typeName
                + "' with " + effectiveArgs.size() + " argument(s)"
                + (lastFailure != null ? ": " + lastFailure.getMessage() : ""));
    }

    private Class<?> resolveHostClass(String typeName) {
        String[] prefixes = typeName.contains(".")
                ? new String[]{""}
                : new String[]{"java.lang.", "java.util.", "java.io.", "java.net.",
                               "java.lang.reflect.", "java.time.", "java.math."};
        for (String prefix : prefixes) {
            try {
                return Class.forName(prefix + typeName);
            } catch (ClassNotFoundException ignored) {
                // try next prefix
            }
        }
        return null;
    }
    
    private Object[] convertArgsForConstructor(Constructor<?> constructor, Object[] args) {
        Class<?>[] paramTypes = constructor.getParameterTypes();
        Object[] converted = new Object[args.length];
        
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            Class<?> paramType = paramTypes[i];
            
            if (arg == null) {
                converted[i] = null;
            } else if (paramType == int.class) {
                converted[i] = ((Number) arg).intValue();
            } else if (paramType == long.class) {
                converted[i] = ((Number) arg).longValue();
            } else if (paramType == double.class) {
                converted[i] = ((Number) arg).doubleValue();
            } else if (paramType == float.class) {
                converted[i] = ((Number) arg).floatValue();
            } else if (paramType == boolean.class) {
                converted[i] = arg;
            } else if (paramType == char.class) {
                converted[i] = arg;
            } else if (paramType == byte.class) {
                converted[i] = ((Number) arg).byteValue();
            } else if (paramType == short.class) {
                converted[i] = ((Number) arg).shortValue();
            } else {
                converted[i] = arg;
            }
        }
        
        return converted;
    }
    
}
