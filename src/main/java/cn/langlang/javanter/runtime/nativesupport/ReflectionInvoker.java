package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.model.LambdaObject;
import cn.langlang.javanter.runtime.model.MethodReferenceObject;
import java.lang.reflect.*;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
                return invokeMethod(target, accessible, args);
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
    
    public static Method findBestMatch(Class<?> targetClass, String methodName, 
                                        List<Object> args) {
        return findBestMatch(targetClass, methodName, args, false);
    }

    public static Method findBestMatch(Class<?> targetClass, String methodName,
                                       List<Object> args,
                                       BiFunction<Object, Class<?>, Object> specialConverter) {
        return findBestMatch(targetClass, methodName, args, false, specialConverter);
    }

    /**
     * Finds the best matching method, optionally including non-public declared methods
     * (needed to reach private/protected methods from script code).
     */
    public static Method findBestMatch(Class<?> targetClass, String methodName,
                                       List<Object> args, boolean includeNonPublic) {
        return findBestMatch(targetClass, methodName, args, includeNonPublic, null);
    }

    public static Method findBestMatch(Class<?> targetClass, String methodName,
                                       List<Object> args, boolean includeNonPublic,
                                       BiFunction<Object, Class<?>, Object> specialConverter) {
        List<Method> candidates = new ArrayList<>();
        List<Object> effectiveArgs = args != null ? args : List.of();
        
        for (Method method : targetClass.getMethods()) {
            if (method.getName().equals(methodName)
                    && isCompatible(method.getParameterTypes(), method.isVarArgs(), effectiveArgs,
                            specialConverter)) {
                candidates.add(method);
            }
        }

        if (includeNonPublic) {
            Set<String> seen = new LinkedHashSet<>();
            for (Method candidate : candidates) {
                seen.add(signatureKey(candidate));
            }
            Class<?> current = targetClass;
            while (current != null) {
                for (Method method : current.getDeclaredMethods()) {
                    if (method.isBridge() || method.isSynthetic()) {
                        continue;
                    }
                    if (!method.getName().equals(methodName)) {
                        continue;
                    }
                    if (!isCompatible(method.getParameterTypes(), method.isVarArgs(), effectiveArgs,
                            specialConverter)) {
                        continue;
                    }
                    if (seen.add(signatureKey(method))) {
                        candidates.add(method);
                    }
                }
                current = current.getSuperclass();
            }
        }
        
        if (candidates.isEmpty()) {
            return null;
        }
        
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        
        return selectMostSpecific(candidates, effectiveArgs);
    }

    private static String signatureKey(Method method) {
        StringBuilder key = new StringBuilder(method.getName()).append('(');
        for (Class<?> parameterType : method.getParameterTypes()) {
            key.append(parameterType.getName()).append(',');
        }
        return key.append(')').toString();
    }
    
    public static Constructor<?> findBestConstructor(Class<?> targetClass, List<Object> args) {
        return findBestConstructor(targetClass, args, null);
    }

    public static Constructor<?> findBestConstructor(Class<?> targetClass, List<Object> args,
                                                     BiFunction<Object, Class<?>, Object> specialConverter) {
        List<Constructor<?>> candidates = new ArrayList<>();
        List<Object> effectiveArgs = args != null ? args : List.of();
        
        for (Constructor<?> constructor : targetClass.getConstructors()) {
            if (isCompatible(constructor.getParameterTypes(), constructor.isVarArgs(), effectiveArgs,
                    specialConverter)) {
                candidates.add(constructor);
            }
        }

        if (candidates.isEmpty()) {
            for (Constructor<?> constructor : targetClass.getDeclaredConstructors()) {
                if (isCompatible(constructor.getParameterTypes(), constructor.isVarArgs(), effectiveArgs,
                        specialConverter)) {
                    candidates.add(constructor);
                }
            }
        }
        
        if (candidates.isEmpty()) {
            return null;
        }
        
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        
        return selectMostSpecificConstructor(candidates, effectiveArgs);
    }
    
    /**
     * Checks that every supplied argument can be converted to the corresponding
     * parameter type (not merely that the counts agree).
     */
    private static boolean isCompatible(Class<?>[] paramTypes, boolean isVarArgs, 
                                         List<Object> args,
                                         BiFunction<Object, Class<?>, Object> specialConverter) {
        if (isVarArgs) {
            int fixedParams = paramTypes.length - 1;
            if (args.size() < fixedParams) {
                return false;
            }
            Class<?> varArgType = paramTypes[fixedParams].getComponentType();
            // An explicit array in the varargs slot (also accepts Object[]/List that
            // can be converted to the declared array type).
            if (args.size() == paramTypes.length) {
                Object candidate = args.get(fixedParams);
                if (candidate != null && (candidate.getClass().isArray() || candidate instanceof List)) {
                    for (int i = 0; i < fixedParams; i++) {
                        if (!isConvertible(args.get(i), paramTypes[i], specialConverter)) {
                            return false;
                        }
                    }
                    return true;
                }
            }
            for (int i = 0; i < fixedParams; i++) {
                if (!isConvertible(args.get(i), paramTypes[i], specialConverter)) {
                    return false;
                }
            }
            for (int i = fixedParams; i < args.size(); i++) {
                if (!isConvertible(args.get(i), varArgType, specialConverter)) {
                    return false;
                }
            }
            return true;
        }

        if (paramTypes.length != args.size()) {
            return false;
        }
        for (int i = 0; i < paramTypes.length; i++) {
            if (!isConvertible(args.get(i), paramTypes[i], specialConverter)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isConvertible(Object value, Class<?> targetType,
                                         BiFunction<Object, Class<?>, Object> specialConverter) {
        if (value == null) {
            // null is acceptable for reference types; primitives get their default.
            return true;
        }
        if (targetType.isPrimitive()) {
            if (targetType == boolean.class) {
                return value instanceof Boolean;
            }
            if (targetType == char.class) {
                return value instanceof Character || value instanceof Number
                        || (value instanceof String && ((String) value).length() == 1);
            }
            return value instanceof Number || value instanceof Character;
        }
        if (targetType.isArray()) {
            return value instanceof List || value.getClass().isArray()
                    || targetType.isInstance(value);
        }
        if (targetType.isInstance(value)) {
            return true;
        }
        if (specialConverter != null && targetType.isInterface()
                && (value instanceof LambdaObject || value instanceof MethodReferenceObject)) {
            return true;
        }
        if (Number.class.isAssignableFrom(targetType) && value instanceof Number) {
            return true;
        }
        // CharSequence-style leniency: String to Appendable/CharSequence etc.
        if (targetType.isAssignableFrom(String.class) && value instanceof String) {
            return true;
        }
        return false;
    }
    
    private static Method selectMostSpecific(List<Method> candidates, List<Object> args) {
        Method best = candidates.get(0);
        int bestScore = computeMatchScore(best, args);
        
        for (int i = 1; i < candidates.size(); i++) {
            Method candidate = candidates.get(i);
            int score = computeMatchScore(candidate, args);
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        
        return best;
    }
    
    private static Constructor<?> selectMostSpecificConstructor(List<Constructor<?>> candidates, 
                                                                 List<Object> args) {
        Constructor<?> best = candidates.get(0);
        int bestScore = computeConstructorMatchScore(best, args);
        
        for (int i = 1; i < candidates.size(); i++) {
            Constructor<?> candidate = candidates.get(i);
            int score = computeConstructorMatchScore(candidate, args);
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        
        return best;
    }
    
    private static int computeMatchScore(Method method, List<Object> args) {
        return computeMatchScore(method.getParameterTypes(), method.isVarArgs(), args);
    }

    private static int computeConstructorMatchScore(Constructor<?> constructor, List<Object> args) {
        return computeMatchScore(constructor.getParameterTypes(), constructor.isVarArgs(), args);
    }

    private static int computeMatchScore(Class<?>[] paramTypes, boolean isVarArgs, List<Object> args) {
        int score = 0;
        int fixedParams = isVarArgs ? paramTypes.length - 1 : paramTypes.length;
        
        for (int i = 0; i < fixedParams && i < args.size(); i++) {
            score += scoreArgument(args.get(i), paramTypes[i]);
        }

        if (isVarArgs && args.size() >= fixedParams) {
            Class<?> varArgType = paramTypes[fixedParams].getComponentType();
            for (int i = fixedParams; i < args.size(); i++) {
                score += scoreArgument(args.get(i), varArgType);
            }
        }
        
        return score;
    }

    private static int scoreArgument(Object arg, Class<?> paramType) {
        if (arg == null) {
            return 1;
        }
        if (paramType.isInstance(arg)) {
            return 10;
        }
        if (paramType.isPrimitive() && arg instanceof Number) {
            return 5;
        }
        if (paramType.isPrimitive() && arg instanceof Character) {
            return 5;
        }
        return 1;
    }
}
