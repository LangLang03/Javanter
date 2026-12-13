package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.annotation.AbstractAnnotationProcessor;
import cn.langlang.javanter.annotation.ProcessingEnvironment;
import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;

/** One declaration pass per source or enclosing type. Publication happens after validation. */
public final class DeclarationExecutor extends AbstractASTVisitor<ScriptClass> {
    private final Interpreter interpreter;
    private final TypeScope scope;
    private final List<AbstractAnnotationProcessor> processors;
    private final GenericSignatures signatures = new GenericSignatures();

    private DeclarationExecutor(Interpreter interpreter, TypeScope scope, List<AbstractAnnotationProcessor> processors) {
        this.interpreter = interpreter;
        this.scope = scope;
        this.processors = processors;
    }

    public static Map<String, ScriptClass> declare(Interpreter engine, Environment symbols, String file,
            String pkg, List<TypeDeclaration> types, List<AbstractAnnotationProcessor> processors) {
        var scope = new TypeScope(symbols, file, pkg, null, new LinkedHashMap<>());
        new DeclarationExecutor(engine, scope, processors).declare(types);
        return scope.exports();
    }

    // Resolve forward references in the inheritance graph before binding members.
    private void declare(List<TypeDeclaration> types) {
        Map<String, TypeDeclaration> pending = new LinkedHashMap<>();
        for (var type : types) {
            if (pending.put(type.getName(), type) != null) {
                throw new IllegalArgumentException("Duplicate type: " + type.getName());
            }
        }
        Set<String> visiting = new HashSet<>();
        for (var type : types) link(type, pending, visiting);
    }

    private void link(TypeDeclaration type, Map<String, TypeDeclaration> pending, Set<String> visiting) {
        if (!pending.containsKey(type.getName())) return;
        if (!visiting.add(type.getName())) throw new IllegalArgumentException("Cyclic inheritance: " + type.getName());
        List<Type> parents = new ArrayList<>();
        if (type instanceof ClassDeclaration cls) {
            if (cls.getSuperClass() != null) parents.add(cls.getSuperClass());
            parents.addAll(cls.getInterfaces());
        } else if (type instanceof InterfaceDeclaration iface) parents.addAll(iface.getExtendsInterfaces());
        else if (type instanceof EnumDeclaration enumeration) parents.addAll(enumeration.getInterfaces());
        else if (type instanceof RecordDeclaration record) parents.addAll(record.getImplementsInterfaces());
        for (Type parent : parents) {
            var dependency = pending.get(parent.getName());
            if (dependency != null) link(dependency, pending, visiting);
        }
        type.accept(this);
        visiting.remove(type.getName());
        pending.remove(type.getName());
    }

    @Override
    public ScriptClass visitClassDeclaration(ClassDeclaration node) {
        String name = node.getName();
        String qualifiedName = scope.qualify(name);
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
            scriptClass.setGenericInfo(signatures.createGenericClassInfo(node, scriptClass));
        }

        // Nested types are registered under their qualified name only; registering the
        // bare simple name would leak them into the global scope and collide.
        scope.register(scriptClass);

        if (node.getPermittedSubtypes() != null && !node.getPermittedSubtypes().isEmpty()) {
            scriptClass.setPermittedSubtypes(node.getPermittedSubtypes());
        }

        for (FieldDeclaration field : node.getFields()) {
            ScriptField scriptField = new ScriptField(
                field.getName(), field.getModifiers(), field.getType(),
                field.getInitializer(), scriptClass, field.getAnnotations());
            scriptClass.addField(scriptField);

            if (scriptClass.getGenericInfo() != null) {
                var genericFieldType = signatures.createGenericType(field.getType(), scriptClass.getGenericInfo());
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
                scriptMethod.setGenericInfo(signatures.createGenericMethodInfo(method, scriptMethod, scriptClass));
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

        nested(scriptClass, node.getNestedTypes());

        processAnnotations(node, scriptClass);

        if ((node.getModifiers() & Modifier.ABSTRACT) == 0) {
            DeclarationValidator.checkAbstractMethodsImplemented(scriptClass);
        }

        if (scriptClass.isGenericClass()) {
            signatures.generateBridgeMethods(scriptClass);
        }

        return scriptClass;
    }

    private void processAnnotations(ClassDeclaration node, ScriptClass type) {
        var environment = new ProcessingEnvironment(scope.symbols());
        processors.forEach(environment::registerProcessor);
        environment.invokeProcessorsForClass(node, type);
    }

    private void nested(ScriptClass owner, List<TypeDeclaration> nestedTypes) {
        if (nestedTypes == null || nestedTypes.isEmpty()) return;
        var nested = new DeclarationExecutor(interpreter, scope.nested(owner), processors);
        var environment = scope.symbols().push();
        environment.setCurrentClass(owner);
        interpreter.inScope(environment, () -> {
            nested.declare(nestedTypes);
            return null;
        });
    }

    @Override
    public ScriptClass visitInterfaceDeclaration(InterfaceDeclaration node) {
        String name = node.getName();
        String qualifiedName = scope.qualify(name);

        List<ScriptClass> extendsInterfaces = new ArrayList<>();
        for (Type iface : node.getExtendsInterfaces()) {
            extendsInterfaces.add(interpreter.resolveClass(iface));
        }

        ScriptClass scriptClass = new ScriptClass(name, qualifiedName, node.getModifiers(),
                                                  null, extendsInterfaces, node);

        scope.register(scriptClass);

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

        nested(scriptClass, node.getNestedTypes());

        return scriptClass;
    }

    @Override
    public ScriptClass visitEnumDeclaration(EnumDeclaration node) {
        var type = new EnumDeclarationHandler(interpreter).handle(node, scope);
        nested(type, node.getNestedTypes());
        return type;
    }

    @Override
    public ScriptClass visitAnnotationDeclaration(AnnotationDeclaration node) {
        String name = node.getName();
        String qualifiedName = scope.qualify(name);
        int modifiers = node.getModifiers() | Modifier.INTERFACE | Modifier.ABSTRACT;
        ScriptClass scriptClass = new ScriptClass(name, qualifiedName, modifiers,
                                                  null, new ArrayList<>(), node);

        scope.register(scriptClass);

        // Annotation elements are exposed as abstract accessor methods so that
        // reflection metadata over script annotations can see them.
        for (AnnotationDeclaration.AnnotationElement element : node.getElements()) {
            ScriptMethod accessor = new ScriptMethod(
                element.getName(), Modifier.PUBLIC | Modifier.ABSTRACT, element.getType(),
                new ArrayList<>(), false, null, scriptClass, false, false, new ArrayList<>());
            scriptClass.addMethod(accessor);
        }

        return scriptClass;
    }

    @Override
    public ScriptClass visitRecordDeclaration(RecordDeclaration node) {
        var type = new RecordDeclarationHandler(interpreter).handle(node, scope);
        nested(type, node.getNestedTypes());
        return type;
    }
}
