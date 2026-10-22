package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.model.LambdaObject;
import cn.langlang.javanter.runtime.model.MethodReferenceObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.BiFunction;

/**
 * Overload resolution for host (reflection) calls.
 *
 * <p>Extracted from {@code ReflectionInvoker}, which had grown to combine argument
 * conversion, the actual reflective invocation and the candidate selection/scoring
 * rules. Keeping selection separate makes it testable and makes {@code
 * ReflectionInvoker} about "invoke exactly this member".</p>
 */
public final class ReflectionMatcher {
    private ReflectionMatcher() {}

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
        // A Character argument matches char exactly; other primitive targets are only
        // widening candidates. Without the preference, overload resolution could pick
        // Character.isDigit(int) over Character.isDigit(char).
        if (paramType == char.class && arg instanceof Character) {
            return 9;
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
