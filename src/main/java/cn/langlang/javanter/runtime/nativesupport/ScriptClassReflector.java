package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.declaration.AnnotationDeclaration;
import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.declaration.InterfaceDeclaration;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;

/**
 * Java reflection API subset over a {@link ScriptClass} handle: hierarchy, members,
 * constructors, modifiers, record/enum/sealed metadata and annotation values.
 *
 * <p>Split out of the former script reflection dispatcher (which handled Class, Method
 * and Field handles in one class).</p>
 */
final class ScriptClassReflector {
    private final ExecutionEngine interpreter;
    private final ScriptReflectionMetadata metadata;

    ScriptClassReflector(ExecutionEngine interpreter) {
        this.interpreter = interpreter;
        this.metadata = new ScriptReflectionMetadata(interpreter);
    }

    Object invokeScriptClassMethod(ScriptClass scriptClass, String methodName, List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
            switch (methodName) {
                case "getName":
                    return ReflectionSupport.binaryName(scriptClass);
                case "getSimpleName":
                    return scriptClass.getName();
                case "getCanonicalName":
                case "getTypeName":
                    return ReflectionSupport.canonicalName(scriptClass);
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
                    return ReflectionSupport.arrayOf(scriptClass.getInterfaces());
                case "getEnclosingClass":
                case "getDeclaringClass":
                    return scriptClass.getEnclosingClass();
                case "getEnclosingMethod":
                case "getEnclosingConstructor":
                    return null;
                case "getNestHost":
                    return nestHost(scriptClass);
                case "getNestMembers":
                    return ReflectionSupport.arrayOf(nestMembers(scriptClass));
                case "getDeclaredClasses":
                case "getClasses":
                    return ReflectionSupport.arrayOf(scriptClass.getNestedTypes());
                case "getFields":
                    return ReflectionSupport.arrayOf(allFields(scriptClass, true));
                case "getDeclaredFields":
                    return ReflectionSupport.arrayOf(allFields(scriptClass, false));
                case "getMethods":
                    return ReflectionSupport.arrayOf(allMethods(scriptClass, true));
                case "getDeclaredMethods":
                    return ReflectionSupport.arrayOf(allMethods(scriptClass, false));
                case "getConstructors":
                case "getDeclaredConstructors":
                    return constructors(scriptClass);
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
                    return ReflectionSupport.arrayOf(metadata.typeVariables(scriptClass.getTypeParameters(), scriptClass, null));
                case "getRecordComponents":
                    return ReflectionSupport.arrayOf(metadata.recordComponents(scriptClass));
                case "getEnumConstants":
                    return scriptClass instanceof ScriptEnum
                            ? ((ScriptEnum) scriptClass).values() : null;
                case "getPermittedSubclasses": {
                    List<Object> values = new ArrayList<>();
                    for (cn.langlang.javanter.ast.type.Type permitted
                            : scriptClass.getPermittedSubtypes()) {
                        values.add(resolveTypeValue(permitted));
                    }
                    return ReflectionSupport.arrayOf(values);
                }
                case "getAnnotations":
                case "getDeclaredAnnotations":
                    return ReflectionSupport.arrayOf(metadata.annotationsOf(scriptClass));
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

    /** Constructors including the implicit no-arg constructor Java always has. */
    private Object[] constructors(ScriptClass scriptClass) {
        List<ScriptMethod> values = new ArrayList<>(scriptClass.getConstructors());
        if (values.isEmpty() && hasImplicitDefaultConstructor(scriptClass)) {
            values.add(syntheticDefaultConstructor(scriptClass));
        }
        return values.toArray();
    }

    private ScriptMethod findConstructorByTypes(ScriptClass scriptClass,
                                                List<Object> parameterTypes) {
        for (ScriptMethod constructor : scriptClass.getConstructors()) {
            if (matchesParameterTypes(constructor, parameterTypes)) {
                return constructor;
            }
        }
        // Java synthesizes an implicit no-arg constructor when a class declares none.
        // Reflection must see it, otherwise getDeclaredConstructor() fails for classes
        // that are perfectly constructible via `new`.
        if (parameterTypes.isEmpty() && hasImplicitDefaultConstructor(scriptClass)) {
            return syntheticDefaultConstructor(scriptClass);
        }
        return null;
    }

    private boolean hasImplicitDefaultConstructor(ScriptClass scriptClass) {
        if (!scriptClass.getConstructors().isEmpty()) {
            return false;
        }
        if (scriptClass instanceof ScriptEnum) {
            return false;
        }
        int modifiers = scriptClass.getModifiers();
        if ((modifiers & cn.langlang.javanter.ast.misc.Modifier.RECORD) != 0
                || (modifiers & cn.langlang.javanter.ast.misc.Modifier.INTERFACE) != 0) {
            return false;
        }
        return true;
    }

    private ScriptMethod syntheticDefaultConstructor(ScriptClass scriptClass) {
        ScriptMethod constructor = new ScriptMethod(
                "<init>",
                scriptClass.getModifiers() & cn.langlang.javanter.ast.misc.Modifier.PUBLIC,
                null, new ArrayList<>(), false, null, scriptClass, true, false,
                new ArrayList<>());
        return constructor;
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
        return ReflectionSupport.resolveTypeValue(interpreter, type);
    }

    private List<Object> resolveTypeValues(List<cn.langlang.javanter.ast.type.Type> types) {
        return ReflectionSupport.resolveTypeValues(interpreter, types);
    }
}
