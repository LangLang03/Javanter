package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.model.LambdaObject;
import cn.langlang.javanter.runtime.model.MethodReferenceObject;
import java.lang.reflect.*;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Single reflection bridge between the interpreter and host Java code.
 *
 * <p>All host method/constructor invocations should go through this class so that
 * argument conversion, overload resolution, varargs handling, accessibility and
 * exception propagation behave consistently.</p>
 */
public final class ReflectionInvoker {
    private ReflectionInvoker() {}

    /**
     * Finds and invokes the best matching <em>public</em> method.
     */
    public static Object invokeMethod(Object target, Method method, List<Object> args) {
        return invokeMethod(target, method, args, null);
    }

    /**
     * @param specialConverter optional converter used for script-only values (lambdas,
     *                         method references) that need to be turned into a host
     *                         functional interface before the call
     */
    public static Object invokeMethod(Object target, Method method, List<Object> args,
                                      BiFunction<Object, Class<?>, Object> specialConverter) {
        try {
            Object[] convertedArgs = convertArguments(method.getParameterTypes(),
                    method.isVarArgs(), args, specialConverter);
            makeAccessible(method);
            return method.invoke(target, convertedArgs);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Cannot invoke method '" + method.getName()
                    + "' with arguments " + args + ": " + e.getMessage(), e);
        } catch (IllegalAccessException e) {
            // The method may be declared on a non-public implementation class (e.g.
            // java.lang.ProcessImpl). Retry through the public superclass/interface
            // declaration of the same signature.
            Method accessible = findAccessibleDeclaration(method);
            if (accessible != null && accessible != method) {
                // Keep the lambda/method-reference converter: dropping it here made
                // calls through non-public implementation classes (Stream.anyMatch,
                // List.replaceAll, ...) fail with "argument type mismatch".
                return invokeMethod(target, accessible, args, specialConverter);
            }
            throw new RuntimeException("Cannot access method: " + method.getName(), e);
        } catch (InvocationTargetException e) {
            throw propagate(e.getCause());
        }
    }

    private static Method findAccessibleDeclaration(Method method) {
        Class<?> declaringClass = method.getDeclaringClass();
        Class<?>[] parameterTypes = method.getParameterTypes();
        for (Class<?> current = declaringClass.getSuperclass(); current != null;
             current = current.getSuperclass()) {
            if (!Modifier.isPublic(current.getModifiers())) {
                continue;
            }
            try {
                Method candidate = current.getMethod(method.getName(), parameterTypes);
                if (Modifier.isPublic(candidate.getModifiers())) {
                    return candidate;
                }
            } catch (NoSuchMethodException ignored) {
                // keep walking up
            }
        }
        for (Class<?> iface : declaringClass.getInterfaces()) {
            if (!Modifier.isPublic(iface.getModifiers())) {
                continue;
            }
            try {
                Method candidate = iface.getMethod(method.getName(), parameterTypes);
                if (Modifier.isPublic(candidate.getModifiers())) {
                    return candidate;
                }
            } catch (NoSuchMethodException ignored) {
                // try next interface
            }
        }
        return null;
    }

    public static Object invokeStaticMethod(Method method, List<Object> args) {
        return invokeMethod(null, method, args);
    }

    public static Object invokeStaticMethod(Method method, List<Object> args,
                                            BiFunction<Object, Class<?>, Object> specialConverter) {
        return invokeMethod(null, method, args, specialConverter);
    }

    public static Object invokeConstructor(Constructor<?> constructor, List<Object> args) {
        return invokeConstructor(constructor, args, null);
    }

    public static Object invokeConstructor(Constructor<?> constructor, List<Object> args,
                                           BiFunction<Object, Class<?>, Object> specialConverter) {
        try {
            Object[] convertedArgs = convertArguments(constructor.getParameterTypes(),
                    constructor.isVarArgs(), args, specialConverter);
            makeAccessible(constructor);
            return constructor.newInstance(convertedArgs);
        } catch (InstantiationException e) {
            throw new RuntimeException("Cannot instantiate: " + e.getMessage(), e);
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Cannot access constructor: " + e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Cannot invoke constructor of "
                    + constructor.getDeclaringClass().getName() + " with arguments " + args
                    + ": " + e.getMessage(), e);
        } catch (InvocationTargetException e) {
            throw propagate(e.getCause());
        }
    }

    public static Object getFieldValue(Object target, Field field) {
        try {
            makeAccessible(field);
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Cannot access field: " + field.getName(), e);
        }
    }

    public static void setFieldValue(Object target, Field field, Object value) {
        try {
            makeAccessible(field);
            field.set(target, convertArgument(value, field.getType()));
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Cannot set field: " + field.getName(), e);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Cannot assign value " + value + " to field "
                    + field.getName() + " of type " + field.getType().getName(), e);
        }
    }

    public static Object getStaticFieldValue(Field field) {
        return getFieldValue(null, field);
    }

    public static void setStaticFieldValue(Field field, Object value) {
        setFieldValue(null, field, value);
    }

    /**
     * Propagates a host exception without hiding its real type.
     *
     * <p>Checked exceptions cannot be thrown from a method that does not declare them,
     * so they are wrapped in an {@link InterpreterException} whose {@code cause} is
     * kept intact. The script-side catch matcher unwraps that cause, therefore
     * {@code catch (IOException e)} still works for exceptions thrown by reflected
     * host methods.</p>
     */
    public static RuntimeException propagate(Throwable cause) {
        if (cause instanceof RuntimeException) {
            return (RuntimeException) cause;
        }
        if (cause instanceof Error) {
            throw (Error) cause;
        }
        String message = cause != null ? cause.getMessage() : null;
        return new InterpreterException(message, cause);
    }

    /** Makes a member accessible, ignoring JDK 9+ module-access restrictions. */
    public static void makeAccessibleQuietly(AccessibleObject accessibleObject) {
        makeAccessible(accessibleObject);
    }

    private static void makeAccessible(AccessibleObject accessibleObject) {
        try {
            if (!accessibleObject.isAccessible()) {
                accessibleObject.setAccessible(true);
            }
        } catch (RuntimeException e) {
            // JDK 9+ module system: java.base non-open packages reject setAccessible.
            // The member is still usable if it was public and exported; let the
            // invocation itself report a clear error if that is not the case.
        }
    }

    private static Object[] convertArguments(Class<?>[] paramTypes, boolean isVarArgs,
                                              List<Object> args,
                                              BiFunction<Object, Class<?>, Object> specialConverter) {
        List<Object> effectiveArgs = args != null ? args : List.of();
        if (!isVarArgs) {
            Object[] converted = new Object[paramTypes.length];
            for (int i = 0; i < paramTypes.length; i++) {
                converted[i] = i < effectiveArgs.size()
                        ? convertArgument(effectiveArgs.get(i), paramTypes[i], specialConverter)
                        : null;
            }
            return converted;
        }

        int fixedParams = paramTypes.length - 1;
        Object[] converted = new Object[paramTypes.length];

        for (int i = 0; i < fixedParams; i++) {
            converted[i] = i < effectiveArgs.size()
                    ? convertArgument(effectiveArgs.get(i), paramTypes[i], specialConverter) : null;
        }

        Class<?> varArgArrayType = paramTypes[fixedParams];
        Class<?> varArgType = varArgArrayType.getComponentType();

        // Passing an array directly for the varargs slot must not be wrapped again.
        if (effectiveArgs.size() == paramTypes.length) {
            Object candidate = effectiveArgs.get(fixedParams);
            if (candidate != null) {
                if (varArgArrayType.isInstance(candidate)) {
                    converted[fixedParams] = candidate;
                    return converted;
                }
                Object convertedCandidate = TypeConverter.convertToArray(candidate, varArgArrayType);
                if (varArgArrayType.isInstance(convertedCandidate)) {
                    converted[fixedParams] = convertedCandidate;
                    return converted;
                }
            }
        }

        int varArgCount = Math.max(0, effectiveArgs.size() - fixedParams);
        Object varArgArray = Array.newInstance(varArgType, varArgCount);
        for (int i = 0; i < varArgCount; i++) {
            Object element = convertArgument(effectiveArgs.get(fixedParams + i), varArgType,
                    specialConverter);
            Array.set(varArgArray, i, element);
        }
        converted[fixedParams] = varArgArray;

        return converted;
    }

    /**
     * Converts a script value to the requested host parameter type.
     *
     * <p>Handles null-to-primitive defaults, numeric widening/narrowing, boxing,
     * char conversions and array conversion from {@code List}/{@code Object[]}.</p>
     */
    /**
     * Converts constructor arguments to the declared parameter types (including
     * varargs packing). Single implementation shared by every host-construction path.
     */
    public static Object[] convertArgumentsFor(Constructor<?> constructor, Object[] args) {
        List<Object> effectiveArgs = args != null ? Arrays.asList(args) : List.of();
        return convertArguments(constructor.getParameterTypes(), constructor.isVarArgs(),
                effectiveArgs, null);
    }

    public static Object convertArgument(Object value, Class<?> targetType) {
        return convertArgument(value, targetType, null);
    }

    public static Object convertArgument(Object value, Class<?> targetType,
                                         BiFunction<Object, Class<?>, Object> specialConverter) {
        if (targetType == null) {
            return value;
        }
        if (specialConverter != null
                && (value instanceof LambdaObject || value instanceof MethodReferenceObject)) {
            Object converted = specialConverter.apply(value, targetType);
            if (converted != null) {
                return converted;
            }
        }
        if (value == null) {
            if (targetType.isPrimitive()) {
                return TypeConstants.getDefaultValue(targetType.getName());
            }
            return null;
        }
        if (targetType.isArray()) {
            return TypeConverter.convertToArray(value, targetType);
        }
        if (targetType.isInstance(value)) {
            return value;
        }
        if (targetType == char.class) {
            if (value instanceof Character) {
                return value;
            }
            if (value instanceof Number) {
                return (char) ((Number) value).intValue();
            }
            if (value instanceof String && ((String) value).length() == 1) {
                return ((String) value).charAt(0);
            }
        }
        if (targetType.isPrimitive() || targetType.isAssignableFrom(value.getClass())) {
            return TypeConverter.convertToType(value, targetType);
        }
        if (Number.class.isAssignableFrom(targetType) && value instanceof Number) {
            return TypeConverter.convertToType(value, targetType);
        }
        return value;
    }

}
