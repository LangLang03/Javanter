package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import java.lang.reflect.*;
import java.util.*;

/**
 * Dispatches operations on host reflection member handles:
 * {@code Method}, {@code Field} and {@code Constructor}.
 *
 * <p>Split out of the former {@code ReflectionMemberDispatcher}.</p>
 */
final class HostMemberDispatcher {
    private final ExecutionEngine interpreter;
    private final LambdaSupport lambdaSupport;

    HostMemberDispatcher(ExecutionEngine interpreter, LambdaSupport lambdaSupport) {
        this.interpreter = interpreter;
        this.lambdaSupport = lambdaSupport;
    }

    Object invokeReflectionMethod(Method method, String methodName, List<Object> args) {
        try {
            if (methodName.equals("invoke")) {
                // Route through the reflection bridge so arguments get converted and
                // target exceptions are unwrapped instead of being swallowed.
                if (args.isEmpty()) {
                    return ReflectionInvoker.invokeMethod(null, method, new ArrayList<>());
                }
                Object invokeTarget = args.get(0);
                List<Object> invokeArgs = args.size() > 1
                        ? new ArrayList<>(args.subList(1, args.size())) : new ArrayList<>();
                return ReflectionInvoker.invokeMethod(invokeTarget, method, invokeArgs);
            }

            switch (methodName) {
                case "getName":
                    return method.getName();
                case "getReturnType":
                    return method.getReturnType();
                case "getParameterTypes":
                    return method.getParameterTypes();
                case "getGenericReturnType":
                    return method.getGenericReturnType();
                case "getGenericParameterTypes":
                    return method.getGenericParameterTypes();
                case "getGenericExceptionTypes":
                    return method.getGenericExceptionTypes();
                case "getParameters":
                    return method.getParameters();
                case "getParameterCount":
                    return method.getParameterCount();
                case "getParameterAnnotations":
                    return method.getParameterAnnotations();
                case "getExceptionTypes":
                    return method.getExceptionTypes();
                case "getTypeParameters":
                    return method.getTypeParameters();
                case "getDeclaringClass":
                    return method.getDeclaringClass();
                case "getModifiers":
                    return method.getModifiers();
                case "isVarArgs":
                    return method.isVarArgs();
                case "isDefault":
                    return method.isDefault();
                case "isSynthetic":
                    return method.isSynthetic();
                case "isBridge":
                    return method.isBridge();
                case "setAccessible":
                    method.setAccessible((Boolean) args.get(0));
                    return null;
                case "trySetAccessible":
                    return method.trySetAccessible();
                case "getAnnotation":
                    return method.getAnnotation(ReflectionSupport.annotationClass(args.get(0)));
                case "getDeclaredAnnotation":
                    return method.getDeclaredAnnotation(ReflectionSupport.annotationClass(args.get(0)));
                case "getAnnotations":
                    return method.getAnnotations();
                case "getDeclaredAnnotations":
                    return method.getDeclaredAnnotations();
                case "isAnnotationPresent":
                    return method.isAnnotationPresent(ReflectionSupport.annotationClass(args.get(0)));
                case "isAccessible":
                    return overrideEnabled(method);
                default:
                    return null;
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Method reflection error: " + e.getMessage(), e);
        }
    }

    Object invokeFieldMethod(Field field, String methodName, List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
            switch (methodName) {
                case "getName":
                    return field.getName();
                case "getType":
                    return field.getType();
                case "getDeclaringClass":
                    return field.getDeclaringClass();
                case "getModifiers":
                    return field.getModifiers();
                case "setAccessible":
                    field.setAccessible((Boolean) effectiveArgs.get(0));
                    return null;
                case "getGenericType":
                    return field.getGenericType();
                case "getAnnotation":
                    return field.getAnnotation(ReflectionSupport.annotationClass(effectiveArgs.get(0)));
                case "getDeclaredAnnotation":
                    return field.getDeclaredAnnotation(ReflectionSupport.annotationClass(effectiveArgs.get(0)));
                case "getAnnotations":
                    return field.getAnnotations();
                case "getDeclaredAnnotations":
                    return field.getDeclaredAnnotations();
                case "isAnnotationPresent":
                    return field.isAnnotationPresent(ReflectionSupport.annotationClass(effectiveArgs.get(0)));
                case "isEnumConstant":
                    return field.isEnumConstant();
                case "isSynthetic":
                    return field.isSynthetic();
                case "trySetAccessible":
                    return field.trySetAccessible();
                case "isAccessible":
                    return overrideEnabled(field);
                case "get":
                    return readField(field, effectiveArgs);
                case "getInt":
                    return field.getInt(targetArg(effectiveArgs));
                case "getLong":
                    return field.getLong(targetArg(effectiveArgs));
                case "getDouble":
                    return field.getDouble(targetArg(effectiveArgs));
                case "getFloat":
                    return field.getFloat(targetArg(effectiveArgs));
                case "getBoolean":
                    return field.getBoolean(targetArg(effectiveArgs));
                case "getChar":
                    return field.getChar(targetArg(effectiveArgs));
                case "getByte":
                    return field.getByte(targetArg(effectiveArgs));
                case "getShort":
                    return field.getShort(targetArg(effectiveArgs));
                case "set":
                    field.set(targetArg(effectiveArgs),
                            ReflectionInvoker.convertArgument(effectiveArgs.size() > 1
                                    ? effectiveArgs.get(1) : null, field.getType()));
                    return null;
                case "setInt":
                    field.setInt(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).intValue());
                    return null;
                case "setLong":
                    field.setLong(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).longValue());
                    return null;
                case "setDouble":
                    field.setDouble(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).doubleValue());
                    return null;
                case "setBoolean":
                    field.setBoolean(targetArg(effectiveArgs), (Boolean) effectiveArgs.get(1));
                    return null;
                case "setChar":
                    field.setChar(targetArg(effectiveArgs),
                            effectiveArgs.get(1) instanceof Character
                                    ? (Character) effectiveArgs.get(1)
                                    : (char) ((Number) effectiveArgs.get(1)).intValue());
                    return null;
                case "setFloat":
                    field.setFloat(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).floatValue());
                    return null;
                case "setByte":
                    field.setByte(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).byteValue());
                    return null;
                case "setShort":
                    field.setShort(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).shortValue());
                    return null;
                default:
                    throw new RuntimeException(
                            "Unsupported Field operation: " + methodName);
            }
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Field reflection error: " + e.getMessage(), e);
        }
    }

    private Object targetArg(List<Object> args) {
        return args.isEmpty() ? null : args.get(0);
    }

    private Object readField(Field field, List<Object> args) throws IllegalAccessException {
        Object target = targetArg(args);
        if (field.getType() == int.class) return field.getInt(target);
        if (field.getType() == long.class) return field.getLong(target);
        if (field.getType() == double.class) return field.getDouble(target);
        if (field.getType() == float.class) return field.getFloat(target);
        if (field.getType() == boolean.class) return field.getBoolean(target);
        if (field.getType() == char.class) return field.getChar(target);
        if (field.getType() == short.class) return field.getShort(target);
        if (field.getType() == byte.class) return field.getByte(target);
        return field.get(target);
    }

    Object invokeConstructorMethod(Constructor<?> constructor, String methodName,
                                   List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
            switch (methodName) {
                case "newInstance":
                    return ReflectionInvoker.invokeConstructor(constructor, effectiveArgs);
                case "getName":
                    return constructor.getName();
                case "getParameterTypes":
                    return constructor.getParameterTypes();
                case "getGenericParameterTypes":
                    return constructor.getGenericParameterTypes();
                case "getParameters":
                    return constructor.getParameters();
                case "getParameterCount":
                    return constructor.getParameterCount();
                case "getParameterAnnotations":
                    return constructor.getParameterAnnotations();
                case "getExceptionTypes":
                    return constructor.getExceptionTypes();
                case "getGenericExceptionTypes":
                    return constructor.getGenericExceptionTypes();
                case "getTypeParameters":
                    return constructor.getTypeParameters();
                case "getDeclaringClass":
                    return constructor.getDeclaringClass();
                case "getModifiers":
                    return constructor.getModifiers();
                case "isVarArgs":
                    return constructor.isVarArgs();
                case "isSynthetic":
                    return constructor.isSynthetic();
                case "setAccessible":
                    constructor.setAccessible((Boolean) effectiveArgs.get(0));
                    return null;
                case "trySetAccessible":
                    return constructor.trySetAccessible();
                case "getAnnotation":
                    return constructor.getAnnotation(ReflectionSupport.annotationClass(effectiveArgs.get(0)));
                case "getDeclaredAnnotation":
                    return constructor.getDeclaredAnnotation(ReflectionSupport.annotationClass(effectiveArgs.get(0)));
                case "getAnnotations":
                    return constructor.getAnnotations();
                case "getDeclaredAnnotations":
                    return constructor.getDeclaredAnnotations();
                case "isAnnotationPresent":
                    return constructor.isAnnotationPresent(ReflectionSupport.annotationClass(effectiveArgs.get(0)));
                case "isAccessible":
                    return overrideEnabled(constructor);
                default:
                    throw new RuntimeException(
                            "Unsupported Constructor operation: " + methodName);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Constructor reflection error: " + e.getMessage(), e);
        }
    }


    // Script calls to the legacy reflection API query the override flag, even for instance members.
    @SuppressWarnings("deprecation")
    private static boolean overrideEnabled(AccessibleObject member) {
        return member.isAccessible();
    }
}
