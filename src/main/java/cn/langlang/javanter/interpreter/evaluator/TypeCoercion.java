package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.model.LambdaObject;
import cn.langlang.javanter.runtime.model.MethodReferenceObject;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.nativesupport.StandardLibrary;
import cn.langlang.javanter.runtime.nativesupport.TypeRegistry;
import java.util.ArrayList;
import java.util.List;

/**
 * Cast validation and type compatibility rules for values against script types.
 *
 * <p>Extracted from {@code ExpressionEvaluator} to keep the evaluator focused on
 * evaluating expressions; this class knows how casts, type variables, arrays and
 * host/script class identity interact.</p>
 */
public final class TypeCoercion {
    private final Interpreter interpreter;
    private final TypeRegistry typeRegistry;

    TypeCoercion(Interpreter interpreter, TypeRegistry typeRegistry) {
        this.interpreter = interpreter;
        this.typeRegistry = typeRegistry;
    }

    /**
     * Applies a cast expression: validates the value against the target type and then
     * performs the numeric/wrapper conversion.
     */
    Object cast(Object value, Type targetType) {
        return cast(value, targetType, List.of());
    }

    Object cast(Object value, Type targetType, List<Type> additionalBounds) {
        if (targetType == null) {
            throw new RuntimeException("Cannot cast to null type");
        }

        String typeName = targetType.getName();
        if (typeName == null) {
            throw new RuntimeException("Cannot cast to type with null name");
        }

        if (value == null) {
            if (targetType.getArrayDimensions() == 0 && typeRegistry.isPrimitiveType(typeName)) {
                throw new RuntimeException("Cannot cast null to primitive type '" + typeName + "'");
            }
            return null;
        }

        // Lambda / method reference cast to a functional interface (including
        // intersection casts) is performed by the native bridge.
        if (value instanceof LambdaObject || value instanceof MethodReferenceObject) {
            List<Class<?>> interfaces = new ArrayList<>();
            Class<?> primary = typeRegistry.getClassLiteral(typeName);
            if (primary != null && primary.isInterface()) {
                interfaces.add(primary);
            }
            for (Type bound : additionalBounds) {
                Class<?> boundClass = typeRegistry.getClassLiteral(bound.getName());
                if (boundClass != null && boundClass.isInterface()) {
                    interfaces.add(boundClass);
                }
            }
            if (!interfaces.isEmpty()) {
                StandardLibrary standardLibrary = interpreter.getStdLib();
                if (standardLibrary != null) {
                    return standardLibrary.convertFunctionalArgument(value,
                            interfaces.toArray(new Class<?>[0]));
                }
            }
        }

        // Always validate the cast first. Checking after a conversion could skip the
        // check whenever the conversion produced a new object.
        if (!isTypeCompatible(value, targetType)) {
            throw new RuntimeException("Cannot cast '" + value.getClass().getName() + "' to '"
                    + typeName + (targetType.getArrayDimensions() > 0 ? "[]" : "") + "'");
        }

        for (Type bound : additionalBounds) {
            if (!isTypeCompatible(value, bound)) {
                throw new RuntimeException("Cannot cast '" + value.getClass().getName()
                        + "' to intersection type bound '" + bound.getName() + "'");
            }
        }
        return typeRegistry.castValue(value, typeName);
    }

    boolean isTypeCompatible(Object value, Type targetType) {
        if (targetType == null || targetType.getName() == null) {
            return false;
        }
        String typeName = targetType.getName();
        int arrayDimensions = targetType.getArrayDimensions();

        if (value == null) {
            return arrayDimensions > 0 || !typeRegistry.isPrimitiveType(typeName);
        }

        if (arrayDimensions > 0) {
            return isArrayCastCompatible(value, typeName, arrayDimensions);
        }

        if (value instanceof ScriptClass) {
            // Script class handles are the interpreter's representation of Class values.
            return "Class".equals(typeName) || "java.lang.Class".equals(typeName)
                    || "Object".equals(typeName) || "java.lang.Object".equals(typeName);
        }

        if (typeRegistry.isPrimitiveType(typeName)) {
            return isPrimitiveCompatible(value, typeName);
        }

        if (typeRegistry.isWrapperType(typeName)) {
            Class<?> wrapperClass = typeRegistry.getClassLiteral(typeName);
            if (wrapperClass != null && wrapperClass.isInstance(value)) {
                return true;
            }
        }

        if (value instanceof RuntimeObject) {
            RuntimeObject runtimeObj = (RuntimeObject) value;
            ScriptClass targetClass = interpreter.resolveClass(targetType);
            if (targetClass != null) {
                return targetClass.isAssignableFrom(runtimeObj.getScriptClass());
            }
            Class<?> hostType = typeRegistry.getClassLiteral(typeName);
            if (hostType != null) {
                // Script objects are not host instances, but an anonymous/script class
                // may represent the same logical interface (e.g. java.lang.Runnable).
                return scriptClassMatchesHostType(runtimeObj.getScriptClass(), hostType);
            }
            return isTypeVariableName(typeName);
        }

        Class<?> targetClass = typeRegistry.getClassLiteral(typeName);
        if (targetClass != null) {
            return targetClass.isInstance(value);
        }

        // Unresolvable names can legitimately be method/class type variables (T, E...).
        return isTypeVariableName(typeName);
    }

    /** Whether the component type of an array check can be resolved at all. */
    boolean canResolveArrayType(String componentTypeName) {
        if (componentTypeName == null) {
            return false;
        }
        if (typeRegistry.isPrimitiveType(componentTypeName)) {
            return true;
        }
        if (typeRegistry.getClassLiteral(componentTypeName) != null) {
            return true;
        }
        if (interpreter.resolveHostClass(componentTypeName) != null) {
            return true;
        }
        return interpreter.resolveClass(
                new Type(null, componentTypeName, new ArrayList<>(), 0, new ArrayList<>())) != null;
    }

    boolean checkArrayInstance(Object value, String typeName) {
        if (value == null || !value.getClass().isArray()) {
            return false;
        }
        switch (typeName) {
            case "byte": return value instanceof byte[];
            case "short": return value instanceof short[];
            case "int": return value instanceof int[];
            case "long": return value instanceof long[];
            case "char": return value instanceof char[];
            case "float": return value instanceof float[];
            case "double": return value instanceof double[];
            case "boolean": return value instanceof boolean[];
            default: return true;
        }
    }

    private boolean isArrayCastCompatible(Object value, String typeName, int arrayDimensions) {
        if (!value.getClass().isArray()) {
            return false;
        }
        Class<?> component = value.getClass();
        int dimensions = 0;
        while (component.isArray() && dimensions < arrayDimensions) {
            component = component.getComponentType();
            dimensions++;
        }
        if (dimensions != arrayDimensions) {
            return false;
        }
        return component.getSimpleName().equals(typeName)
                || component.getName().equals(typeName)
                || isHostTypeNamed(component, typeName);
    }

    private boolean isHostTypeNamed(Class<?> clazz, String typeName) {
        if (clazz == null) {
            return false;
        }
        if (clazz.getSimpleName().equals(typeName) || clazz.getName().equals(typeName)) {
            return true;
        }
        for (Class<?> iface : clazz.getInterfaces()) {
            if (isHostTypeNamed(iface, typeName)) {
                return true;
            }
        }
        return isHostTypeNamed(clazz.getSuperclass(), typeName);
    }

    private boolean scriptClassMatchesHostType(ScriptClass scriptClass, Class<?> hostType) {
        if (scriptClass == null) {
            return false;
        }
        if (scriptClass.getName().equals(hostType.getSimpleName())
                || scriptClass.getQualifiedName().equals(hostType.getName())) {
            return true;
        }
        for (ScriptClass iface : scriptClass.getInterfaces()) {
            if (scriptClassMatchesHostType(iface, hostType)) {
                return true;
            }
        }
        return scriptClassMatchesHostType(scriptClass.getSuperClass(), hostType);
    }

    private boolean isTypeVariableName(String typeName) {
        if (typeName == null) {
            return false;
        }
        ScriptClass current = interpreter.getCurrentEnv().getCurrentClass();
        while (current != null) {
            for (cn.langlang.javanter.ast.type.TypeParameter parameter : current.getTypeParameters()) {
                if (typeName.equals(parameter.getName())) {
                    return true;
                }
            }
            current = current.getEnclosingClass();
        }
        return false;
    }

    private boolean isPrimitiveCompatible(Object value, String typeName) {
        // Casts (unlike assignments) allow numeric narrowing/widening conversions.
        switch (typeName) {
            case "int":
            case "long":
            case "short":
            case "byte":
                return value instanceof Number || value instanceof Character;
            case "char":
                return value instanceof Character || value instanceof Number;
            case "boolean":
                return value instanceof Boolean;
            case "float":
            case "double":
                return value instanceof Number || value instanceof Character;
            default:
                return false;
        }
    }
}
