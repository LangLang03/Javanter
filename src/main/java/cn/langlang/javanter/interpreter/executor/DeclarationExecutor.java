package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.misc.EnumConstant;
import cn.langlang.javanter.ast.statement.BlockStatement;
import cn.langlang.javanter.ast.statement.LocalVariableDeclaration;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.generics.*;
import java.util.*;

public class DeclarationExecutor extends AbstractASTVisitor<Object> {
    private final Interpreter interpreter;
    private final EnumDeclarationHandler enumHandler;
    private final RecordDeclarationHandler recordHandler;

    public DeclarationExecutor(Interpreter interpreter) {
        this.interpreter = interpreter;
        this.enumHandler = new EnumDeclarationHandler(interpreter);
        this.recordHandler = new RecordDeclarationHandler(interpreter);
    }

    @Override
    public Object visitClassDeclaration(ClassDeclaration node) {
        String name = node.getName();
        String qualifiedName = interpreter.qualifyClassName(name);
        ScriptClass superClass = null;

        if (node.getSuperClass() != null) {
            superClass = interpreter.resolveClass(node.getSuperClass());
            if (superClass != null && (superClass.getModifiers() & Modifier.FINAL) != 0) {
                throw new RuntimeException("Cannot inherit from final class '" + superClass.getName() + "'");
            }
            if (superClass != null && (superClass.getModifiers() & Modifier.SEALED) != 0) {
                DeclarationValidator.validateSealedSubclass(name, node.getModifiers(), superClass);
            }
        }

        List<ScriptClass> interfaces = new ArrayList<>();
        for (Type iface : node.getInterfaces()) {
            ScriptClass ifaceClass = interpreter.resolveClass(iface);
            if (ifaceClass != null && (ifaceClass.getModifiers() & Modifier.SEALED) != 0) {
                DeclarationValidator.validateSealedSubclass(name, node.getModifiers(), ifaceClass);
            }
            interfaces.add(ifaceClass);
        }

        ScriptClass scriptClass = new ScriptClass(name, qualifiedName, node.getModifiers(),
                                                  superClass, interfaces, node);

        if (node.getTypeParameters() != null && !node.getTypeParameters().isEmpty()) {
            scriptClass.setTypeParameters(node.getTypeParameters());
            GenericClassInfo genericInfo = createGenericClassInfo(node, scriptClass);
            scriptClass.setGenericInfo(genericInfo);
        }

        // Nested types are registered under their qualified name only; registering the
        // bare simple name would leak them into the global scope and collide.
        if (!interpreter.isNestedRegistration()) {
            interpreter.getGlobalEnv().defineClass(name, scriptClass);
        }
        if (!qualifiedName.equals(name)) {
            interpreter.getGlobalEnv().defineClass(qualifiedName, scriptClass);
        }
        interpreter.getLoadedClasses().put(
                interpreter.isNestedRegistration() ? qualifiedName : name, scriptClass);

        if (node.getPermittedSubtypes() != null && !node.getPermittedSubtypes().isEmpty()) {
            scriptClass.setPermittedSubtypes(node.getPermittedSubtypes());
        }

        for (FieldDeclaration field : node.getFields()) {
            ScriptField scriptField = new ScriptField(
                field.getName(), field.getModifiers(), field.getType(),
                field.getInitializer(), scriptClass, field.getAnnotations());
            scriptClass.addField(scriptField);

            if (scriptClass.getGenericInfo() != null) {
                GenericType genericFieldType = createGenericType(field.getType(), scriptClass.getGenericInfo());
                scriptClass.getGenericInfo().registerGenericField(field.getName(), genericFieldType);
            }
        }

        for (MethodDeclaration method : node.getMethods()) {
            if ((method.getModifiers() & Modifier.NATIVE) != 0) {
                throw new RuntimeException("Native methods are not supported: " +
                    node.getName() + "." + method.getName() + "()");
            }
            ScriptMethod scriptMethod = new ScriptMethod(
                method.getName(), method.getModifiers(), method.getReturnType(),
                method.getParameters(), method.isVarArgs(), method.getBody(),
                scriptClass, false, method.isDefault(), method.getAnnotations());
            scriptMethod.setExceptionTypes(method.getExceptionTypes());

            if (method.getTypeParameters() != null && !method.getTypeParameters().isEmpty()) {
                scriptMethod.setTypeParameters(method.getTypeParameters());
                GenericMethodInfo genericMethodInfo = createGenericMethodInfo(method, scriptMethod, scriptClass);
            }

            scriptClass.addMethod(scriptMethod);

            DeclarationValidator.checkFinalMethodOverride(scriptMethod, superClass);
        }

        for (ConstructorDeclaration constructor : node.getConstructors()) {
            ScriptMethod scriptMethod = new ScriptMethod(
                constructor.getName(), constructor.getModifiers(), null,
                constructor.getParameters(), false, constructor.getBody(),
                scriptClass, true, false, constructor.getAnnotations());
            scriptMethod.setExceptionTypes(constructor.getExceptionTypes());
            scriptClass.addConstructor(scriptMethod);
        }

        for (InitializerBlock init : node.getInitializers()) {
            if (init.isStatic()) {
                scriptClass.addStaticInitializer(init);
            } else {
                scriptClass.addInstanceInitializer(init);
            }
        }

        registerNestedTypes(scriptClass, qualifiedName, node.getNestedTypes());

        processAnnotations(node, scriptClass);

        if ((node.getModifiers() & Modifier.ABSTRACT) == 0) {
            DeclarationValidator.checkAbstractMethodsImplemented(scriptClass);
        }

        if (scriptClass.isGenericClass()) {
            generateBridgeMethods(scriptClass);
        }

        return null;
    }

    private GenericClassInfo createGenericClassInfo(ClassDeclaration node, ScriptClass scriptClass) {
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

    private GenericMethodInfo createGenericMethodInfo(MethodDeclaration method, ScriptMethod scriptMethod,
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

    private GenericType createGenericType(Type type, GenericClassInfo classInfo) {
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

        try {
            return Class.forName(typeName);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private void generateBridgeMethods(ScriptClass scriptClass) {
        if (scriptClass.getGenericInfo() == null) return;

        List<ScriptMethod> bridges = TypeErasure.generateBridgeMethods(scriptClass, scriptClass.getGenericInfo());
        for (ScriptMethod bridge : bridges) {
            scriptClass.addMethod(bridge);
            scriptClass.getGenericInfo().addBridgeMethod(bridge);
        }
    }

    private void processAnnotations(ClassDeclaration classDecl, ScriptClass scriptClass) {
        cn.langlang.javanter.annotation.ProcessingEnvironment env =
            new cn.langlang.javanter.annotation.ProcessingEnvironment(interpreter, interpreter.getGlobalEnv());

        for (cn.langlang.javanter.annotation.AnnotationProcessor processor : interpreter.getAnnotationProcessors()) {
            if (processor instanceof cn.langlang.javanter.annotation.AbstractAnnotationProcessor) {
                env.registerProcessor((cn.langlang.javanter.annotation.AbstractAnnotationProcessor) processor);
            }
        }

        env.invokeProcessorsForClass(classDecl, scriptClass);
    }

    /**
     * Registers a nested type (class, enum, record, interface or annotation) and
     * returns the registered {@link ScriptClass}.
     *
     * <p>The declaration is dispatched through the normal visitor while a nested
     * registration prefix is active. That single mechanism keeps every declaration
     * kind consistent: qualified naming, fields, methods, constructors, initializer
     * blocks, generic info and nested-in-nested types all come from the regular code
     * path instead of a parallel implementation that silently dropped enum/record/
     * interface/annotation members.</p>
     */
    private ScriptClass registerNestedType(TypeDeclaration nested, String simpleName, String fullName) {
        String enclosingQualifiedName = fullName.endsWith("." + simpleName)
                ? fullName.substring(0, fullName.length() - simpleName.length() - 1)
                : fullName;
        String previousPrefix = interpreter.beginNestedRegistration(enclosingQualifiedName);
        try {
            nested.accept(this);
        } finally {
            interpreter.endNestedRegistration(previousPrefix);
        }
        return interpreter.getGlobalEnv().getClass(fullName);
    }

    private void registerNestedTypes(ScriptClass owner, String ownerQualifiedName,
                                     List<TypeDeclaration> nestedTypes) {
        if (nestedTypes == null) {
            return;
        }
        for (TypeDeclaration nested : nestedTypes) {
            ScriptClass nestedClass = registerNestedType(nested, nested.getName(),
                    ownerQualifiedName + "." + nested.getName());
            if (nestedClass != null) {
                nestedClass.setEnclosingClass(owner);
                owner.addNestedType(nestedClass);
            }
        }
    }

    @Override
    public Object visitInterfaceDeclaration(InterfaceDeclaration node) {
        String name = node.getName();
        String qualifiedName = interpreter.qualifyClassName(name);

        List<ScriptClass> extendsInterfaces = new ArrayList<>();
        for (Type iface : node.getExtendsInterfaces()) {
            extendsInterfaces.add(interpreter.resolveClass(iface));
        }

        ScriptClass scriptClass = new ScriptClass(name, qualifiedName, node.getModifiers(),
                                                  null, extendsInterfaces, node);

        if (!interpreter.isNestedRegistration()) {
            interpreter.getGlobalEnv().defineClass(name, scriptClass);
        }
        if (!qualifiedName.equals(name)) {
            interpreter.getGlobalEnv().defineClass(qualifiedName, scriptClass);
        }
        interpreter.getLoadedClasses().put(
                interpreter.isNestedRegistration() ? qualifiedName : name, scriptClass);

        if (node.getPermittedSubtypes() != null && !node.getPermittedSubtypes().isEmpty()) {
            scriptClass.setPermittedSubtypes(node.getPermittedSubtypes());
        }

        for (MethodDeclaration method : node.getMethods()) {
            // Interface members are implicitly public; abstract ones (anything that is
            // neither default nor static) are implicitly abstract.
            int methodModifiers = method.getModifiers() | Modifier.PUBLIC;
            if ((methodModifiers & Modifier.DEFAULT) == 0
                    && (methodModifiers & Modifier.STATIC) == 0
                    && (methodModifiers & Modifier.PRIVATE) == 0) {
                methodModifiers |= Modifier.ABSTRACT;
            }
            ScriptMethod scriptMethod = new ScriptMethod(
                method.getName(), methodModifiers, method.getReturnType(),
                method.getParameters(), method.isVarArgs(), method.getBody(),
                scriptClass, false, method.isDefault(), method.getAnnotations());
            scriptClass.addMethod(scriptMethod);
        }

        for (FieldDeclaration constant : node.getConstants()) {
            // Interface fields are implicitly public static final.
            int fieldModifiers = constant.getModifiers()
                    | Modifier.PUBLIC | Modifier.STATIC | Modifier.FINAL;
            ScriptField scriptField = new ScriptField(
                constant.getName(), fieldModifiers, constant.getType(),
                constant.getInitializer(), scriptClass, constant.getAnnotations());
            scriptClass.addField(scriptField);
        }

        boolean hasFunctionalInterface = false;
        for (Annotation ann : node.getAnnotations()) {
            if (ann.getTypeName().equals("FunctionalInterface") ||
                ann.getTypeName().endsWith(".FunctionalInterface")) {
                hasFunctionalInterface = true;
                break;
            }
        }

        if (hasFunctionalInterface) {
            int abstractMethodCount = 0;
            for (MethodDeclaration method : node.getMethods()) {
                if ((method.getModifiers() & Modifier.DEFAULT) == 0 &&
                    (method.getModifiers() & Modifier.STATIC) == 0) {
                    abstractMethodCount++;
                }
            }
            if (abstractMethodCount != 1) {
                throw new RuntimeException("@FunctionalInterface annotation requires exactly one abstract method, but " +
                    name + " has " + abstractMethodCount + " abstract methods");
            }
        }

        registerNestedTypes(scriptClass, qualifiedName, node.getNestedTypes());

        return null;
    }

    @Override
    public Object visitEnumDeclaration(EnumDeclaration node) {
        return enumHandler.handle(node);
    }

    @Override
    public Object visitAnnotationDeclaration(AnnotationDeclaration node) {
        String name = node.getName();
        String qualifiedName = interpreter.qualifyClassName(name);
        int modifiers = node.getModifiers() | Modifier.INTERFACE | Modifier.ABSTRACT;
        ScriptClass scriptClass = new ScriptClass(name, qualifiedName, modifiers,
                                                  null, new ArrayList<>(), node);

        if (!interpreter.isNestedRegistration()) {
            interpreter.getGlobalEnv().defineClass(name, scriptClass);
        }
        if (!qualifiedName.equals(name)) {
            interpreter.getGlobalEnv().defineClass(qualifiedName, scriptClass);
        }
        interpreter.getLoadedClasses().put(
                interpreter.isNestedRegistration() ? qualifiedName : name, scriptClass);

        // Annotation elements are exposed as abstract accessor methods so that
        // reflection metadata over script annotations can see them.
        for (AnnotationDeclaration.AnnotationElement element : node.getElements()) {
            ScriptMethod accessor = new ScriptMethod(
                element.getName(), Modifier.PUBLIC | Modifier.ABSTRACT, element.getType(),
                new ArrayList<>(), false, null, scriptClass, false, false, new ArrayList<>());
            scriptClass.addMethod(accessor);
        }

        return null;
    }

    @Override
    public Object visitRecordDeclaration(RecordDeclaration node) {
        return recordHandler.handle(node);
    }

    @Override
    public Object visitFieldDeclaration(FieldDeclaration node) {
        return null;
    }

    @Override
    public Object visitMethodDeclaration(MethodDeclaration node) {
        return null;
    }

    @Override
    public Object visitConstructorDeclaration(ConstructorDeclaration node) {
        return null;
    }

    @Override
    public Object visitInitializerBlock(InitializerBlock node) {
        // Declaration-time visitor: blocks are registered by visitClassDeclaration and
        // executed by ClassInitializer / the construction path. Executing them here
        // would run them at load time.
        return null;
    }

    @Override
    public Object visitParameterDeclaration(ParameterDeclaration node) {
        return null;
    }

    @Override
    public Object visitLocalVariableDeclaration(LocalVariableDeclaration node) {
        for (LocalVariableDeclaration.VariableDeclarator declarator : node.getDeclarators()) {
            Object value = null;
            if (declarator.getInitializer() != null) {
                value = declarator.getInitializer().accept(interpreter.getExpressionEvaluator());
            }
            interpreter.getCurrentEnv().defineVariable(declarator.getName(), value);
        }
        return null;
    }

    @Override
    public Object visitEnumConstant(EnumConstant node) {
        return null;
    }
}
