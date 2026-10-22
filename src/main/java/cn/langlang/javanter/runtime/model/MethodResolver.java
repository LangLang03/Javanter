package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.type.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Overload resolution and argument/parameter matching for script classes.
 *
 * <p>This logic was previously embedded in {@link ScriptClass}, which made that model
 * class a "God Class" mixing data, resolution and reflection API. Resolution is now a
 * cohesive, side-effect free component; {@code ScriptClass} keeps thin delegating
 * methods so the public API is unchanged.</p>
 */
public final class MethodResolver {
    public static final int MATCH_SCORE_EXACT = 3;
    public static final int MATCH_SCORE_WIDENING = 2;
    public static final int MATCH_SCORE_COMPATIBLE = 1;
    public static final int MATCH_SCORE_NONE = -1;

    private MethodResolver() {}

    /**
     * Returns all methods with the given name visible on {@code type}, including
     * inherited ones that are not overridden by an equal-signature declaration.
     */
    public static List<ScriptMethod> getMethods(ScriptClass type, String name) {
        List<ScriptMethod> result = new ArrayList<>();
        List<ScriptMethod> localMethods = type.getMethods().get(name);
        if (localMethods != null) {
            result.addAll(localMethods);
        }
        if (type.getSuperClass() != null) {
            List<ScriptMethod> superMethods = getMethods(type.getSuperClass(), name);
            for (ScriptMethod superMethod : superMethods) {
                if (!isMethodOverridden(superMethod, localMethods)) {
                    result.add(superMethod);
                }
            }
        }
        return result;
    }

    private static boolean isMethodOverridden(ScriptMethod superMethod,
                                              List<ScriptMethod> localMethods) {
        if (localMethods == null) {
            return false;
        }
        for (ScriptMethod localMethod : localMethods) {
            // A super method is hidden only by a method with the *same signature*, not
            // merely by a method that happens to have the same parameter count.
            if (signaturesMatch(localMethod, superMethod)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Compares two methods for Java signature equality (name, parameter types and
     * varargs flag). Type variables are compared by their declared name, which is
     * sufficient for the erasure-level resolution performed here.
     */
    public static boolean signaturesMatch(ScriptMethod first, ScriptMethod second) {
        if (first == null || second == null) {
            return false;
        }
        if (!first.getName().equals(second.getName())) {
            return false;
        }
        List<ParameterDeclaration> firstParams = first.getParameters();
        List<ParameterDeclaration> secondParams = second.getParameters();
        if (firstParams.size() != secondParams.size()) {
            return false;
        }
        if (first.isVarArgs() != second.isVarArgs()) {
            return false;
        }
        for (int i = 0; i < firstParams.size(); i++) {
            Type firstType = firstParams.get(i).getType();
            Type secondType = secondParams.get(i).getType();
            if (firstType == null || secondType == null) {
                if (firstType != secondType) {
                    return false;
                }
                continue;
            }
            if (!Objects.equals(firstType.getName(), secondType.getName())) {
                return false;
            }
            int firstDims = firstType.getArrayDimensions();
            int secondDims = secondType.getArrayDimensions();
            // Script-declared varargs parameters keep their scalar type and carry the
            // varargs flag, native ones may already be an array; compare the effective
            // component type so both representations are considered equal.
            if (first.isVarArgs() && i == firstParams.size() - 1) {
                firstDims = Math.max(0, firstDims - 1);
                secondDims = Math.max(0, secondDims - 1);
            }
            if (firstDims != secondDims) {
                return false;
            }
        }
        return true;
    }

    /** Resolves the most specific method for the given argument list. */
    public static ScriptMethod getMethod(ScriptClass type, String name, List<Object> args) {
        List<ScriptMethod> candidates = getMethods(type, name);
        ScriptMethod bestMatch = null;
        int bestScore = MATCH_SCORE_NONE;

        for (ScriptMethod method : candidates) {
            int score = computeMatchScore(method, args);
            if (score > bestScore) {
                bestScore = score;
                bestMatch = method;
            }
        }

        return bestMatch;
    }

    /**
     * Scores how well the given argument list matches the given method/constructor.
     *
     * @return a non-negative score for a compatible call, {@link #MATCH_SCORE_NONE}
     *         when the arguments do not fit the parameters
     */
    public static int matchScore(ScriptMethod method, List<Object> args) {
        return computeMatchScore(method, args);
    }

    private static int computeMatchScore(ScriptMethod method, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
        List<ParameterDeclaration> params = method.getParameters();
        boolean varArgs = method.isVarArgs();

        if (!varArgs) {
            if (params.size() != effectiveArgs.size()) {
                return MATCH_SCORE_NONE;
            }
            int score = 0;
            for (int i = 0; i < effectiveArgs.size(); i++) {
                int typeScore = computeTypeMatchScore(effectiveArgs.get(i), params.get(i).getType());
                if (typeScore < 0) {
                    return MATCH_SCORE_NONE;
                }
                score += typeScore;
            }
            return score;
        }

        // Varargs method: reject too few fixed arguments instead of silently matching.
        int fixedCount = params.isEmpty() ? 0 : params.size() - 1;
        if (effectiveArgs.size() < fixedCount) {
            return MATCH_SCORE_NONE;
        }

        int score = 0;
        for (int i = 0; i < fixedCount; i++) {
            int typeScore = computeTypeMatchScore(effectiveArgs.get(i), params.get(i).getType());
            if (typeScore < 0) {
                return MATCH_SCORE_NONE;
            }
            score += typeScore;
        }

        if (params.isEmpty()) {
            // A varargs method without any parameter declaration accepts anything.
            return score + MATCH_SCORE_COMPATIBLE;
        }

        Type varArgsParamType = params.get(fixedCount).getType();
        String varArgsTypeName = varArgsParamType != null ? varArgsParamType.getName() : "Object";
        int elementDims = varArgsParamType != null
                ? Math.max(0, varArgsParamType.getArrayDimensions() - 1) : 0;

        // An explicit array may be passed for the varargs slot (foo(new int[]{1,2})).
        if (effectiveArgs.size() == params.size()
                && isArrayArgument(effectiveArgs.get(fixedCount), varArgsTypeName, elementDims)) {
            return score + MATCH_SCORE_EXACT;
        }

        for (int i = fixedCount; i < effectiveArgs.size(); i++) {
            int typeScore = computeVarArgsElementScore(effectiveArgs.get(i), varArgsTypeName,
                    elementDims);
            if (typeScore < 0) {
                return MATCH_SCORE_NONE;
            }
            score += typeScore;
        }
        return score;
    }

    private static boolean isArrayArgument(Object value, String elementTypeName, int elementDims) {
        if (value == null || !value.getClass().isArray()) {
            return false;
        }
        Class<?> component = value.getClass();
        for (int i = 0; i <= elementDims && component.isArray(); i++) {
            component = component.getComponentType();
        }
        return TypeMatcher.isClassNamed(component, elementTypeName);
    }

    private static int computeVarArgsElementScore(Object value, String elementTypeName,
                                                   int elementDims) {
        if (elementDims > 0) {
            return isArrayArgument(value, elementTypeName, elementDims - 1)
                    ? MATCH_SCORE_EXACT : MATCH_SCORE_NONE;
        }
        return computeTypeMatchScore(value, new Type(null, elementTypeName,
                new ArrayList<>(), 0, new ArrayList<>()));
    }

    private static int computeTypeMatchScore(Object value, Type type) {
        if (type == null) {
            return MATCH_SCORE_COMPATIBLE;
        }
        if (value == null) {
            return TypeMatcher.isPrimitiveType(type.getName())
                    ? MATCH_SCORE_NONE : MATCH_SCORE_COMPATIBLE;
        }

        String typeName = type.getName();
        int arrayDimensions = type.getArrayDimensions();

        if (arrayDimensions > 0) {
            return computeArrayMatchScore(value, typeName, arrayDimensions);
        }

        if (TypeMatcher.isPrimitiveType(typeName)) {
            return computePrimitiveMatchScore(value, typeName);
        }

        if (TypeMatcher.isWrapperType(typeName)) {
            Class<?> wrapperClass = TypeMatcher.getWrapperClass(typeName);
            if (wrapperClass != null && wrapperClass.isInstance(value)) {
                return MATCH_SCORE_WIDENING;
            }
            if (isBoxingCompatible(value, typeName)) {
                return MATCH_SCORE_COMPATIBLE;
            }
        }

        if (value instanceof RuntimeObject) {
            RuntimeObject runtimeObj = (RuntimeObject) value;
            ScriptClass valueClass = runtimeObj.getScriptClass();
            if (valueClass != null) {
                String valueClassName = valueClass.getName();
                if (valueClassName.equals(typeName) || valueClass.getQualifiedName().equals(typeName)) {
                    return MATCH_SCORE_EXACT;
                }
                if (isInterfaceImplementedBy(valueClass, typeName)) {
                    return MATCH_SCORE_WIDENING;
                }
                if (isSubclassOf(valueClass, typeName)) {
                    return MATCH_SCORE_WIDENING;
                }
            }
            return MATCH_SCORE_COMPATIBLE;
        }

        if (value instanceof ScriptClass) {
            ScriptClass scriptClass = (ScriptClass) value;
            if (scriptClass.getName().equals(typeName)
                    || scriptClass.getQualifiedName().equals(typeName)) {
                return MATCH_SCORE_EXACT;
            }
        }

        if (value instanceof Class) {
            Class<?> clazz = (Class<?>) value;
            if (TypeMatcher.isClassNamed(clazz, typeName)) {
                return MATCH_SCORE_EXACT;
            }
        }

        Class<?> valueClass = value.getClass();
        if (TypeMatcher.isClassNamed(valueClass, typeName)) {
            return MATCH_SCORE_EXACT;
        }

        if (TypeMatcher.isAssignableFrom(typeName, valueClass, null)) {
            return MATCH_SCORE_WIDENING;
        }

        return MATCH_SCORE_COMPATIBLE;
    }

    private static int computeArrayMatchScore(Object value, String typeName, int arrayDimensions) {
        if (!value.getClass().isArray()) {
            return MATCH_SCORE_NONE;
        }
        Class<?> component = value.getClass();
        int dims = 0;
        while (component.isArray() && dims < arrayDimensions) {
            component = component.getComponentType();
            dims++;
        }
        if (dims < arrayDimensions) {
            return MATCH_SCORE_NONE;
        }
        if (TypeMatcher.isClassNamed(component, typeName)) {
            return MATCH_SCORE_EXACT;
        }
        if (TypeMatcher.isAssignableFrom(typeName, component, null)) {
            return MATCH_SCORE_WIDENING;
        }
        return MATCH_SCORE_NONE;
    }

    private static int computePrimitiveMatchScore(Object value, String typeName) {
        if (value instanceof Number) {
            Number num = (Number) value;
            switch (typeName) {
                case "int":
                    if (value instanceof Integer) return MATCH_SCORE_EXACT;
                    if (isWideningConvertible(num, typeName)) return MATCH_SCORE_WIDENING;
                    return MATCH_SCORE_NONE;
                case "long":
                    if (value instanceof Long) return MATCH_SCORE_EXACT;
                    if (value instanceof Integer) return MATCH_SCORE_WIDENING;
                    if (isWideningConvertible(num, typeName)) return MATCH_SCORE_COMPATIBLE;
                    return MATCH_SCORE_NONE;
                case "float":
                    if (value instanceof Float) return MATCH_SCORE_EXACT;
                    if (value instanceof Long || value instanceof Integer) return MATCH_SCORE_WIDENING;
                    if (value instanceof Double) return MATCH_SCORE_COMPATIBLE;
                    return MATCH_SCORE_NONE;
                case "double":
                    if (value instanceof Double) return MATCH_SCORE_EXACT;
                    if (value instanceof Float || value instanceof Long || value instanceof Integer) return MATCH_SCORE_WIDENING;
                    return MATCH_SCORE_NONE;
                case "byte":
                    if (value instanceof Byte) return MATCH_SCORE_EXACT;
                    return MATCH_SCORE_NONE;
                case "short":
                    if (value instanceof Short) return MATCH_SCORE_EXACT;
                    if (value instanceof Byte) return MATCH_SCORE_WIDENING;
                    return MATCH_SCORE_NONE;
                case "char":
                    if (value instanceof Character) return MATCH_SCORE_EXACT;
                    return MATCH_SCORE_NONE;
                case "boolean":
                    if (value instanceof Boolean) return MATCH_SCORE_EXACT;
                    return MATCH_SCORE_NONE;
                default:
                    return MATCH_SCORE_NONE;
            }
        }

        if (typeName.equals("boolean") && value instanceof Boolean) return MATCH_SCORE_EXACT;
        if (typeName.equals("char") && value instanceof Character) return MATCH_SCORE_EXACT;

        return MATCH_SCORE_NONE;
    }

    private static boolean isWideningConvertible(Number num, String targetType) {
        if (num instanceof Integer) {
            return targetType.equals("long") || targetType.equals("float") || targetType.equals("double");
        }
        if (num instanceof Long) {
            return targetType.equals("float") || targetType.equals("double");
        }
        if (num instanceof Float) {
            return targetType.equals("double");
        }
        if (num instanceof Double) {
            return false;
        }
        if (num instanceof Byte) {
            return targetType.equals("short") || targetType.equals("int") || targetType.equals("long")
                    || targetType.equals("float") || targetType.equals("double");
        }
        if (num instanceof Short) {
            return targetType.equals("int") || targetType.equals("long")
                    || targetType.equals("float") || targetType.equals("double");
        }
        return false;
    }

    private static boolean isBoxingCompatible(Object value, String typeName) {
        Class<?> wrapper = TypeMatcher.getWrapperClass(typeName);
        return wrapper != null && wrapper.isInstance(value);
    }

    private static boolean isInterfaceImplementedBy(ScriptClass scriptClass, String interfaceName) {
        for (ScriptClass iface : scriptClass.getInterfaces()) {
            if (iface.getName().equals(interfaceName)
                    || iface.getQualifiedName().equals(interfaceName)) {
                return true;
            }
            if (isInterfaceImplementedBy(iface, interfaceName)) {
                return true;
            }
        }
        if (scriptClass.getSuperClass() != null) {
            return isInterfaceImplementedBy(scriptClass.getSuperClass(), interfaceName);
        }
        return false;
    }

    private static boolean isSubclassOf(ScriptClass scriptClass, String superClassName) {
        ScriptClass current = scriptClass.getSuperClass();
        while (current != null) {
            if (current.getName().equals(superClassName)
                    || current.getQualifiedName().equals(superClassName)) {
                return true;
            }
            current = current.getSuperClass();
        }
        return false;
    }
}
