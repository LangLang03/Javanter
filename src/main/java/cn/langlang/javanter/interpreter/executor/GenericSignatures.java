package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.generics.*;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.ArrayList;
import java.util.List;

final class GenericSignatures {
    GenericClassInfo createGenericClassInfo(ClassDeclaration node, ScriptClass scriptClass) {
        List<TypeParameter> typeParams = node.getTypeParameters();

        GenericType genericSuperClass = null;
        if (node.getSuperClass() != null) {
            genericSuperClass = createGenericType(node.getSuperClass(), null);
        }

        List<GenericType> genericInterfaces = new ArrayList<>();
        for (Type iface : node.getInterfaces()) {
            genericInterfaces.add(createGenericType(iface, null));
        }

        return new GenericClassInfo(scriptClass, typeParams, genericSuperClass, genericInterfaces);
    }

    GenericMethodInfo createGenericMethodInfo(MethodDeclaration method, ScriptMethod scriptMethod,
                                                       ScriptClass scriptClass) {
        List<TypeParameter> typeParams = method.getTypeParameters();

        GenericType genericReturnType = null;
        if (method.getReturnType() != null) {
            genericReturnType = createGenericType(method.getReturnType(), scriptClass.getGenericInfo());
        }

        List<GenericType> genericParamTypes = new ArrayList<>();
        for (ParameterDeclaration param : method.getParameters()) {
            genericParamTypes.add(createGenericType(param.getType(), scriptClass.getGenericInfo()));
        }

        GenericMethodInfo methodInfo = new GenericMethodInfo(scriptMethod, typeParams,
            genericReturnType, genericParamTypes);

        if (scriptClass.getGenericInfo() != null) {
            scriptClass.getGenericInfo().registerGenericMethod(method.getName(), methodInfo);
        }

        return methodInfo;
    }

    GenericType createGenericType(Type type, GenericClassInfo classInfo) {
        if (type == null) return null;

        String typeName = type.getName();

        if (classInfo != null) {
            TypeVariableImpl typeVar = classInfo.getTypeVariable(typeName);
            if (typeVar != null) {
                return typeVar;
            }
        }

        if (!type.getTypeArguments().isEmpty()) {
            List<GenericType> typeArgs = new ArrayList<>();
            for (var typeArg : type.getTypeArguments()) {
                typeArgs.add(createGenericTypeFromArgument(typeArg, classInfo));
            }

            Class<?> rawType = tryLoadClass(typeName);
            if (rawType != null) {
                return new ParameterizedTypeImpl(rawType, typeArgs);
            }

            return new ParameterizedTypeImpl(typeName, typeArgs);
        }

        Class<?> rawType = tryLoadClass(typeName);
        if (rawType != null) {
            return new ClassTypeImpl(rawType);
        }

        return new ClassTypeImpl(typeName);
    }

    private GenericType createGenericTypeFromArgument(cn.langlang.javanter.ast.type.TypeArgument typeArg,
                                                       GenericClassInfo classInfo) {
        if (typeArg == null) return new ClassTypeImpl(Object.class);

        var wildcardKind = typeArg.getWildcardKind();

        switch (wildcardKind) {
            case UNBOUNDED:
                return WildcardTypeImpl.unbounded();
            case EXTENDS:
                GenericType extendsBound = createGenericType(typeArg.getBoundType(), classInfo);
                return WildcardTypeImpl.extendsBound(extendsBound);
            case SUPER:
                GenericType superBound = createGenericType(typeArg.getBoundType(), classInfo);
                return WildcardTypeImpl.superBound(superBound);
            default:
                return createGenericType(typeArg.getType(), classInfo);
        }
    }

    private Class<?> tryLoadClass(String typeName) {
        Class<?> primitiveClass = TypeConstants.getPrimitiveClass(typeName);
        if (primitiveClass != null) return primitiveClass;

        Class<?> wrapperClass = TypeConstants.getWrapperClass(typeName);
        if (wrapperClass != null) return wrapperClass;

        if (typeName.equals(TypeConstants.STRING)) return String.class;
        if (typeName.equals(TypeConstants.OBJECT)) return Object.class;
        if (typeName.equals("Class")) return Class.class;

        return cn.langlang.javanter.runtime.ClassLoading.loadClassOrNull(typeName);
    }

    void generateBridgeMethods(ScriptClass scriptClass) {
        if (scriptClass.getGenericInfo() == null) return;

        List<ScriptMethod> bridges = TypeErasure.generateBridgeMethods(scriptClass, scriptClass.getGenericInfo());
        for (ScriptMethod bridge : bridges) {
            scriptClass.addMethod(bridge);
            scriptClass.getGenericInfo().addBridgeMethod(bridge);
        }
    }
}
