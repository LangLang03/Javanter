package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.declaration.AnnotationDeclaration;
import cn.langlang.javanter.ast.declaration.InterfaceDeclaration;
import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.declaration.RecordDeclaration;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.reflect.ReflectionAnnotations;
import cn.langlang.javanter.runtime.reflect.ReflectionTypes;
import cn.langlang.javanter.runtime.reflect.ScriptAnnotationValue;
import cn.langlang.javanter.runtime.reflect.ScriptParameter;
import cn.langlang.javanter.runtime.reflect.ScriptRecordComponentValue;
import java.lang.reflect.Type;
import java.util.*;

/**
 * Reflection support for script reflection handles: {@link ScriptClass},
 * {@link ScriptMethod} and {@link ScriptField}.
 *
 * <p>Script class literals are represented by {@code ScriptClass} handles rather than
 * host {@code Class} objects, so the Java reflection API subset has to be implemented
 * over the script model. Generic metadata uses {@code java.lang.reflect.Type} adapters
 * and annotations are exposed as dynamic proxies (host annotation types) or value
 * objects (script annotation types).</p>
 */
class ScriptReflectionDispatcher {
    private static final List<Object> NO_ANNOTATIONS = Collections.emptyList();
    private final ScriptReflectionMetadata metadata;

    private static Object[] arrayOf(List<?> values) {
        return values != null ? values.toArray() : new Object[0];
    }
    private final ExecutionEngine interpreter;

    ScriptReflectionDispatcher(ExecutionEngine interpreter) {
        this.interpreter = interpreter;
        this.metadata = new ScriptReflectionMetadata(interpreter);
    }

    // ---------------------------------------------------------------- Class

    Object invokeScriptClassMethod(ScriptClass scriptClass, String methodName, List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
            switch (methodName) {
                case "getName":
                case "getSimpleName":
                    return scriptClass.getName();
                case "getCanonicalName":
                case "getTypeName":
                    return scriptClass.getQualifiedName();
                case "getClass":
                    return Class.class;
                case "isInterface":
                    return scriptClass.getAstNode() instanceof InterfaceDeclaration;
                case "isAnnotation":
                    return scriptClass.getAstNode() instanceof AnnotationDeclaration;
                case "isArray":
                case "isPrimitive":
                case "isSynthetic":
                    return false;
                case "isEnum":
                    return scriptClass instanceof ScriptEnum;
                case "isRecord":
                    return scriptClass.isRecord();
                case "isSealed":
                    return scriptClass.isSealed();
                case "getModifiers":
                    return scriptClass.getModifiers();
                case "getSuperclass":
                case "getGenericSuperclass":
                    return scriptClass.getSuperClass();
                case "getInterfaces":
                case "getGenericInterfaces":
                    return arrayOf(scriptClass.getInterfaces());
                case "getEnclosingClass":
                case "getDeclaringClass":
                    return scriptClass.getEnclosingClass();
                case "getEnclosingMethod":
                case "getEnclosingConstructor":
                    return null;
                case "getNestHost":
                    return nestHost(scriptClass);
                case "getNestMembers":
                    return arrayOf(nestMembers(scriptClass));
                case "getDeclaredClasses":
                case "getClasses":
                    return arrayOf(scriptClass.getNestedTypes());
                case "getFields":
                    return arrayOf(allFields(scriptClass, true));
                case "getDeclaredFields":
                    return arrayOf(allFields(scriptClass, false));
                case "getMethods":
                    return arrayOf(allMethods(scriptClass, true));
                case "getDeclaredMethods":
                    return arrayOf(allMethods(scriptClass, false));
                case "getConstructors":
                case "getDeclaredConstructors":
                    return arrayOf(scriptClass.getConstructors());
                case "getField":
                    return requireField(scriptClass, (String) effectiveArgs.get(0), true);
                case "getDeclaredField":
                    return requireField(scriptClass, (String) effectiveArgs.get(0), false);
                case "getMethod": {
                    String name = String.valueOf(effectiveArgs.get(0));
                    List<Object> types = effectiveArgs.size() > 1
                            ? effectiveArgs.subList(1, effectiveArgs.size()) : Collections.emptyList();
                    ScriptMethod method = findMethodByTypes(scriptClass, name, types, true);
                    if (method == null) {
                        throw ReflectionInvoker.propagate(
                                new NoSuchMethodException(scriptClass.getName() + "." + name));
                    }
                    return method;
                }
                case "getDeclaredMethod": {
                    String name = String.valueOf(effectiveArgs.get(0));
                    List<Object> types = effectiveArgs.size() > 1
                            ? effectiveArgs.subList(1, effectiveArgs.size()) : Collections.emptyList();
                    ScriptMethod method = findMethodByTypes(scriptClass, name, types, false);
                    if (method == null) {
                        throw ReflectionInvoker.propagate(
                                new NoSuchMethodException(scriptClass.getName() + "." + name));
                    }
                    return method;
                }
                case "getConstructor":
                case "getDeclaredConstructor": {
                    ScriptMethod constructor = findConstructorByTypes(scriptClass, effectiveArgs);
                    if (constructor == null) {
                        throw ReflectionInvoker.propagate(
                                new NoSuchMethodException(scriptClass.getName() + " constructor"));
                    }
                    return constructor;
                }
                case "getTypeParameters":
                    return arrayOf(metadata.typeVariables(scriptClass.getTypeParameters(), scriptClass, null));
                case "getRecordComponents":
                    return arrayOf(metadata.recordComponents(scriptClass));
                case "getEnumConstants":
                    return scriptClass instanceof ScriptEnum
                            ? ((ScriptEnum) scriptClass).values() : null;
                case "getPermittedSubclasses": {
                    List<Object> values = new ArrayList<>();
                    for (cn.langlang.javanter.ast.type.Type permitted
                            : scriptClass.getPermittedSubtypes()) {
                        values.add(resolveTypeValue(permitted));
                    }
                    return arrayOf(values);
                }
                case "getAnnotations":
                case "getDeclaredAnnotations":
                    return arrayOf(metadata.annotationsOf(scriptClass));
                case "getAnnotation":
                case "getDeclaredAnnotation":
                    return metadata.findClassAnnotationValue(scriptClass, effectiveArgs.get(0));
                case "isAnnotationPresent":
                    return metadata.findClassAnnotationValue(scriptClass, effectiveArgs.get(0)) != null;
                case "isAssignableFrom":
                    return isAssignableFrom(scriptClass,
                            effectiveArgs.isEmpty() ? null : effectiveArgs.get(0));
                case "isInstance":
                    return !effectiveArgs.isEmpty() && scriptClass.isInstance(effectiveArgs.get(0));
                case "cast": {
                    Object value = effectiveArgs.get(0);
                    if (!scriptClass.isInstance(value)) {
                        throw new ClassCastException(
                                "Cannot cast " + value + " to " + scriptClass.getName());
                    }
                    return value;
                }
                case "newInstance":
                    return interpreter.instantiate(scriptClass, effectiveArgs);
                case "getModule":
                case "getPackage":
                    throw new UnsupportedOperationException("Class." + methodName
                            + "() is not supported for script classes");
                case "equals":
                    return effectiveArgs.size() == 1 && effectiveArgs.get(0) instanceof ScriptClass
                            && scriptClass.equals(effectiveArgs.get(0));
                case "hashCode":
                    return scriptClass.hashCode();
                case "toString":
                    return scriptClass.getName();
                default:
                    return null;
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("ScriptClass reflection error: " + e.getMessage(), e);
        }
    }

    private ScriptField requireField(ScriptClass scriptClass, String name, boolean inherited) {
        ScriptField field = inherited ? scriptClass.getField(name)
                : scriptClass.getFields().get(name);
        if (field == null) {
            throw ReflectionInvoker.propagate(
                    new NoSuchFieldException(scriptClass.getName() + "." + name));
        }
        return field;
    }

    private ScriptClass nestHost(ScriptClass scriptClass) {
        ScriptClass host = scriptClass;
        while (host.getEnclosingClass() != null) {
            host = host.getEnclosingClass();
        }
        return host;
    }

    private List<ScriptClass> nestMembers(ScriptClass scriptClass) {
        ScriptClass host = nestHost(scriptClass);
        List<ScriptClass> members = new ArrayList<>();
        members.add(host);
        members.addAll(host.getNestedTypes());
        return members;
    }

    private List<ScriptField> allFields(ScriptClass scriptClass, boolean inherited) {
        Map<String, ScriptField> collected = new LinkedHashMap<>();
        collectFields(scriptClass, collected, inherited);
        return new ArrayList<>(collected.values());
    }

    private void collectFields(ScriptClass scriptClass, Map<String, ScriptField> collected,
                               boolean inherited) {
        if (scriptClass == null) {
            return;
        }
        for (ScriptField field : scriptClass.getFields().values()) {
            collected.putIfAbsent(field.getName(), field);
        }
        if (inherited) {
            collectFields(scriptClass.getSuperClass(), collected, true);
        }
    }

    private List<ScriptMethod> allMethods(ScriptClass scriptClass, boolean inherited) {
        if (!inherited) {
            List<ScriptMethod> own = new ArrayList<>();
            for (List<ScriptMethod> methods : scriptClass.getMethods().values()) {
                own.addAll(methods);
            }
            return own;
        }
        Set<String> names = new LinkedHashSet<>();
        for (ScriptClass current = scriptClass; current != null; current = current.getSuperClass()) {
            names.addAll(current.getMethods().keySet());
        }
        List<ScriptMethod> methods = new ArrayList<>();
        for (String name : names) {
            methods.addAll(scriptClass.getMethods(name));
        }
        return methods;
    }

    private ScriptMethod findMethodByTypes(ScriptClass scriptClass, String name,
                                           List<Object> parameterTypes, boolean inherited) {
        for (ScriptMethod method : allMethods(scriptClass, inherited)) {
            if (method.getName().equals(name) && matchesParameterTypes(method, parameterTypes)) {
                return method;
            }
        }
        return null;
    }

    private ScriptMethod findConstructorByTypes(ScriptClass scriptClass,
                                                List<Object> parameterTypes) {
        for (ScriptMethod constructor : scriptClass.getConstructors()) {
            if (matchesParameterTypes(constructor, parameterTypes)) {
                return constructor;
            }
        }
        return null;
    }

    private boolean matchesParameterTypes(ScriptMethod method, List<Object> typeArguments) {
        List<ParameterDeclaration> parameters = method.getParameters();
        if (!method.isVarArgs() && parameters.size() != typeArguments.size()) {
            return false;
        }
        int fixed = method.isVarArgs() ? parameters.size() - 1 : parameters.size();
        if (method.isVarArgs() && typeArguments.size() < fixed) {
            return false;
        }
        for (int i = 0; i < fixed; i++) {
            if (!typeMatches(parameters.get(i).getType(), typeArguments.get(i), method)) {
                return false;
            }
        }
        if (method.isVarArgs() && !parameters.isEmpty()) {
            // An explicit array may be passed for the varargs slot:
            // getMethod("m", String[].class) for m(String...)
            if (typeArguments.size() == parameters.size()
                    && isArrayValue(typeArguments.get(fixed))) {
                cn.langlang.javanter.ast.type.Type declared = parameters.get(fixed).getType();
                cn.langlang.javanter.ast.type.Type arrayType =
                        new cn.langlang.javanter.ast.type.Type(declared.getToken(),
                                declared.getName(), declared.getTypeArguments(),
                                declared.getArrayDimensions() + 1, declared.getAnnotations());
                if (typeMatches(arrayType, typeArguments.get(fixed), method)) {
                    return true;
                }
            }
            cn.langlang.javanter.ast.type.Type elementType =
                    varArgsElementType(parameters.get(fixed).getType());
            for (int i = fixed; i < typeArguments.size(); i++) {
                if (!typeMatches(elementType, typeArguments.get(i), method)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean isArrayValue(Object value) {
        return value instanceof Class && ((Class<?>) value).isArray();
    }

    private boolean typeMatches(cn.langlang.javanter.ast.type.Type declaredType,
                                Object typeArgument, ScriptMethod context) {
        if (declaredType == null || typeArgument == null) {
            return false;
        }
        String name = declaredType.getName();
        int dimensions = declaredType.getArrayDimensions();
        if (dimensions == 0 && isTypeVariableName(name, context)) {
            // Type variables erase to their bound (usually Object): accept any value.
            return typeArgument instanceof ScriptClass
                    || (typeArgument instanceof Class && !((Class<?>) typeArgument).isPrimitive());
        }
        if (typeArgument instanceof ScriptClass) {
            ScriptClass value = (ScriptClass) typeArgument;
            return value.getName().equals(name) || value.getQualifiedName().equals(name);
        }
        if (typeArgument instanceof Class) {
            Class<?> value = (Class<?>) typeArgument;
            for (int i = 0; i < dimensions; i++) {
                if (!value.isArray()) {
                    return false;
                }
                value = value.getComponentType();
            }
            if (value.isPrimitive()) {
                return value.getName().equals(name);
            }
            return value.getSimpleName().equals(name) || value.getName().equals(name);
        }
        return false;
    }

    private boolean isTypeVariableName(String name, ScriptMethod context) {
        if (context == null) {
            return false;
        }
        for (TypeParameter parameter : context.getTypeParameters()) {
            if (parameter.getName().equals(name)) {
                return true;
            }
        }
        ScriptClass declaringClass = context.getDeclaringClass();
        for (ScriptClass current = declaringClass; current != null;
             current = current.getEnclosingClass()) {
            for (TypeParameter parameter : current.getTypeParameters()) {
                if (parameter.getName().equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private cn.langlang.javanter.ast.type.Type varArgsElementType(
            cn.langlang.javanter.ast.type.Type varArgsType) {
        if (varArgsType == null) {
            return new cn.langlang.javanter.ast.type.Type(null, "Object", null, 0, null);
        }
        return new cn.langlang.javanter.ast.type.Type(null, varArgsType.getName(), new ArrayList<>(),
                Math.max(0, varArgsType.getArrayDimensions() - 1), new ArrayList<>());
    }

    private boolean isAssignableFrom(ScriptClass scriptClass, Object other) {
        if (other instanceof ScriptClass) {
            return scriptClass.isAssignableFrom((ScriptClass) other);
        }
        if (other instanceof Class) {
            Class<?> hostClass = (Class<?>) other;
            return hostClass == Object.class || hostMatches(scriptClass, hostClass);
        }
        return false;
    }

    private boolean hostMatches(ScriptClass scriptClass, Class<?> hostType) {
        if (scriptClass == null) {
            return false;
        }
        if (scriptClass.getName().equals(hostType.getSimpleName())
                || scriptClass.getQualifiedName().equals(hostType.getName())) {
            return true;
        }
        for (ScriptClass iface : scriptClass.getInterfaces()) {
            if (hostMatches(iface, hostType)) {
                return true;
            }
        }
        return hostMatches(scriptClass.getSuperClass(), hostType);
    }

    private Object resolveTypeValue(cn.langlang.javanter.ast.type.Type type) {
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
        ScriptClass scriptClass = interpreter.getGlobalEnv().getClass(name);
        if (scriptClass != null) {
            return scriptClass;
        }
        Class<?> hostClass = cn.langlang.javanter.runtime.model.TypeMatcher.resolveHostClass(name);
        if (hostClass == null) {
            hostClass = Object.class;
        }
        if (dimensions == 0) {
            return hostClass;
        }
        return java.lang.reflect.Array.newInstance(hostClass, new int[dimensions]).getClass();
    }

    private List<Object> resolveTypeValues(List<cn.langlang.javanter.ast.type.Type> types) {
        List<Object> values = new ArrayList<>();
        if (types == null) {
            return values;
        }
        for (cn.langlang.javanter.ast.type.Type type : types) {
            values.add(resolveTypeValue(type));
        }
        return values;
    }






    // ---------------------------------------------------------------- Method

    Object invokeScriptMethodMethod(ScriptMethod scriptMethod, String methodName,
                                    List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
            switch (methodName) {
                case "getName":
                    return scriptMethod.getName();
                case "getReturnType":
                    return resolveTypeValue(scriptMethod.getReturnType());
                case "getGenericReturnType":
                    return ReflectionTypes.valueOf(scriptMethod.getReturnType(),
                            scriptMethod.getDeclaringClass(), scriptMethod);
                case "getParameterTypes":
                    return arrayOf(resolveTypeValues(parameterTypes(scriptMethod)));
                case "getGenericParameterTypes":
                    return arrayOf(ReflectionTypes.valuesOf(parameterTypes(scriptMethod),
                            scriptMethod.getDeclaringClass(), scriptMethod));
                case "getParameters":
                    return arrayOf(parameters(scriptMethod));
                case "getParameterCount":
                    return scriptMethod.getParameters().size();
                case "getParameterAnnotations":
                    return arrayOf(parameterAnnotations(scriptMethod));
                case "getExceptionTypes":
                    return arrayOf(resolveTypeValues(scriptMethod.getExceptionTypes()));
                case "getGenericExceptionTypes":
                    return arrayOf(ReflectionTypes.valuesOf(scriptMethod.getExceptionTypes(),
                            scriptMethod.getDeclaringClass(), scriptMethod));
                case "getTypeParameters":
                    return arrayOf(metadata.typeVariables(scriptMethod.getTypeParameters(),
                            scriptMethod.getDeclaringClass(), scriptMethod));
                case "getDeclaringClass":
                    return scriptMethod.getDeclaringClass();
                case "getModifiers":
                    return scriptMethod.getModifiers();
                case "getAnnotations":
                case "getDeclaredAnnotations":
                    return arrayOf(metadata.annotationsOf(scriptMethod));
                case "getAnnotation":
                case "getDeclaredAnnotation":
                    return metadata.findMethodAnnotationValue(scriptMethod, effectiveArgs.get(0));
                case "isAnnotationPresent":
                    return metadata.findMethodAnnotationValue(scriptMethod, effectiveArgs.get(0)) != null;
                case "isStatic":
                    return scriptMethod.isStatic();
                case "isVarArgs":
                    return scriptMethod.isVarArgs();
                case "isDefault":
                    return scriptMethod.isDefault();
                case "isConstructor":
                    return scriptMethod.isConstructor();
                case "isSynthetic":
                case "isBridge":
                    return false;
                case "setAccessible":
                case "trySetAccessible":
                    return "trySetAccessible".equals(methodName) ? Boolean.TRUE : null;
                case "isAccessible":
                    return true;
                case "invoke": {
                    if (effectiveArgs.isEmpty()) {
                        throw new IllegalArgumentException(
                                "Method.invoke requires a target receiver");
                    }
                    Object receiver = effectiveArgs.get(0);
                    List<Object> callArgs = new ArrayList<>(
                            effectiveArgs.subList(1, effectiveArgs.size()));
                    Object target = scriptMethod.isStatic() ? null : receiver;
                    return interpreter.invokeMethod(target, scriptMethod, callArgs);
                }
                case "newInstance": {
                    ScriptClass declaringClass = scriptMethod.getDeclaringClass();
                    if (declaringClass == null) {
                        throw ReflectionInvoker.propagate(
                                new InstantiationException("Constructor has no declaring class"));
                    }
                    return interpreter.instantiate(declaringClass, effectiveArgs);
                }
                case "toString":
                    return "ScriptMethod[" + scriptMethod.getName() + "]";
                default:
                    return null;
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("ScriptMethod reflection error: " + e.getMessage(), e);
        }
    }

    private List<cn.langlang.javanter.ast.type.Type> parameterTypes(ScriptMethod method) {
        List<cn.langlang.javanter.ast.type.Type> types = new ArrayList<>();
        for (ParameterDeclaration parameter : method.getParameters()) {
            types.add(parameter.getType());
        }
        return types;
    }

    private List<ScriptParameter> parameters(ScriptMethod method) {
        List<ScriptParameter> parameters = new ArrayList<>();
        List<ParameterDeclaration> declared = method.getParameters();
        for (int i = 0; i < declared.size(); i++) {
            ParameterDeclaration parameter = declared.get(i);
            boolean varArgs = method.isVarArgs() && i == declared.size() - 1;
            List<Object> annotations = parameter.getAnnotations().isEmpty()
                    ? NO_ANNOTATIONS
                    : ReflectionAnnotations.values(parameter.getAnnotations(),
                            method.getDeclaringClass(), interpreter);
            cn.langlang.javanter.ast.type.Type parameterType = parameter.getType();
            if (varArgs && parameterType != null) {
                // Java reflection exposes a varargs parameter as its array type.
                parameterType = new cn.langlang.javanter.ast.type.Type(parameterType.getToken(),
                        parameterType.getName(), parameterType.getTypeArguments(),
                        parameterType.getArrayDimensions() + 1, parameterType.getAnnotations());
            }
            parameters.add(new ScriptParameter(parameter.getName(), parameter.getModifiers(),
                    resolveTypeValue(parameterType),
                    ReflectionTypes.valueOf(parameterType, method.getDeclaringClass(), method),
                    varArgs, annotations, method));
        }
        return parameters;
    }

    private List<List<Object>> parameterAnnotations(ScriptMethod method) {
        List<List<Object>> result = new ArrayList<>();
        for (ParameterDeclaration parameter : method.getParameters()) {
            result.add(parameter.getAnnotations().isEmpty() ? NO_ANNOTATIONS
                    : ReflectionAnnotations.values(parameter.getAnnotations(),
                            method.getDeclaringClass(), interpreter));
        }
        return result;
    }



    // ---------------------------------------------------------------- Field

    Object invokeScriptFieldMethod(ScriptField scriptField, String methodName, List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
            switch (methodName) {
                case "getName":
                    return scriptField.getName();
                case "getType":
                    return resolveTypeValue(scriptField.getType());
                case "getGenericType":
                    return ReflectionTypes.valueOf(scriptField.getType(),
                            scriptField.getDeclaringClass(), null);
                case "getDeclaringClass":
                    return scriptField.getDeclaringClass();
                case "getModifiers":
                    return scriptField.getModifiers();
                case "getAnnotations":
                case "getDeclaredAnnotations":
                    return arrayOf(metadata.annotationsOf(scriptField));
                case "getAnnotation":
                case "getDeclaredAnnotation":
                    return metadata.findFieldAnnotationValue(scriptField, effectiveArgs.get(0));
                case "isAnnotationPresent":
                    return metadata.findFieldAnnotationValue(scriptField, effectiveArgs.get(0)) != null;
                case "isStatic":
                    return scriptField.isStatic();
                case "isFinal":
                    return scriptField.isFinal();
                case "isEnumConstant":
                case "isSynthetic":
                    return false;
                case "setAccessible":
                case "trySetAccessible":
                    return "trySetAccessible".equals(methodName) ? Boolean.TRUE : null;
                case "isAccessible":
                    return true;
                case "get":
                    return readScriptField(scriptField, effectiveArgs);
                case "getInt":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).intValue();
                case "getLong":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).longValue();
                case "getDouble":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).doubleValue();
                case "getFloat":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).floatValue();
                case "getBoolean":
                    return (Boolean) readScriptField(scriptField, effectiveArgs);
                case "getShort":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).shortValue();
                case "getByte":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).byteValue();
                case "getChar": {
                    Object character = readScriptField(scriptField, effectiveArgs);
                    return character instanceof Character ? character
                            : (char) ((Number) character).intValue();
                }
                case "set":
                case "setInt":
                case "setLong":
                case "setDouble":
                case "setFloat":
                case "setBoolean":
                case "setShort":
                case "setByte":
                case "setChar":
                    writeScriptField(scriptField, effectiveArgs);
                    return null;
                case "getAnnotatedType":
                    throw new UnsupportedOperationException(
                            "Field.getAnnotatedType() is not supported for script fields");
                case "toString":
                    return "ScriptField[" + scriptField.getName() + "]";
                default:
                    return null;
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("ScriptField reflection error: " + e.getMessage(), e);
        }
    }



    private Object readScriptField(ScriptField scriptField, List<Object> args) {
        if (scriptField.isStatic()) {
            interpreter.initializeClass(scriptField.getDeclaringClass());
            return interpreter.getGlobalEnv().getVariable(staticFieldKey(scriptField));
        }
        Object receiver = args.isEmpty() ? null : args.get(0);
        if (!(receiver instanceof RuntimeObject)) {
            throw new IllegalArgumentException("Field.get requires a script object receiver for "
                    + scriptField.getName());
        }
        return ((RuntimeObject) receiver).getField(scriptField.getName());
    }

    private void writeScriptField(ScriptField scriptField, List<Object> args) {
        Object value = args.size() > 1 ? args.get(1) : null;
        value = coerceFieldValue(value, scriptField.getType());
        if (scriptField.isStatic()) {
            interpreter.initializeClass(scriptField.getDeclaringClass());
            interpreter.getGlobalEnv().defineVariable(staticFieldKey(scriptField), value);
            return;
        }
        Object receiver = args.isEmpty() ? null : args.get(0);
        if (!(receiver instanceof RuntimeObject)) {
            throw new IllegalArgumentException("Field.set requires a script object receiver for "
                    + scriptField.getName());
        }
        ((RuntimeObject) receiver).setField(scriptField.getName(), value);
    }

    private Object coerceFieldValue(Object value, cn.langlang.javanter.ast.type.Type fieldType) {
        if (value == null || fieldType == null || fieldType.getArrayDimensions() > 0) {
            return value;
        }
        ScriptClass scriptClass = interpreter.getGlobalEnv().getClass(fieldType.getName());
        if (scriptClass != null) {
            return value;
        }
        Class<?> targetClass = TypeConstants.getPrimitiveClass(fieldType.getName());
        if (targetClass == null) {
            targetClass = cn.langlang.javanter.runtime.model.TypeMatcher
                    .resolveHostClass(fieldType.getName());
        }
        return targetClass == null ? value : TypeConverter.convertToType(value, targetClass);
    }

    private String staticFieldKey(ScriptField scriptField) {
        ScriptClass declaringClass = scriptField.getDeclaringClass();
        String className = declaringClass != null ? declaringClass.getName() : "";
        return className + "." + scriptField.getName();
    }
}
