package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.ClassDeclaration;
import cn.langlang.javanter.ast.declaration.EnumDeclaration;
import cn.langlang.javanter.ast.declaration.InterfaceDeclaration;
import cn.langlang.javanter.ast.declaration.RecordDeclaration;
import cn.langlang.javanter.ast.declaration.TypeDeclaration;
import cn.langlang.javanter.ast.declaration.FieldDeclaration;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.ast.statement.BlockStatement;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Class initialization (static fields + static initializer blocks) and main-method
 * discovery.
 *
 * <p>Extracted from {@code Interpreter} to keep the interpreter focused on execution
 * orchestration instead of class-lifecycle details.</p>
 */
public class ClassInitializer {
    private final Interpreter interpreter;

    public ClassInitializer(Interpreter interpreter) {
        this.interpreter = interpreter;
    }

    /**
     * Initializes a class: static fields and static initializer blocks are executed
     * once, in source order.
     *
     * <p>Two properties are essential and were previously missing:</p>
     * <ul>
     *   <li><b>re-entrancy guard</b>: a static initializer may reference another static
     *       field or call a static method of the same class. Without the guard that
     *       re-entered this method and recursed until {@link StackOverflowError}.</li>
     *   <li><b>defaults before initializers</b>: fields get their Java default value
     *       before their initializer runs, so a self-reference observes the default
     *       instead of an unset variable.</li>
     * </ul>
     */
    public void initializeClass(ScriptClass scriptClass) {
        if (scriptClass == null) {
            return;
        }

        // JLS 12.4.2: only one thread runs the initializers; others block until it
        // finishes. A re-entrant call from the initializing thread returns immediately
        // (it observes the partially initialized class, as Java does).
        synchronized (scriptClass) {
            while (scriptClass.getInitState() == ScriptClass.INITIALIZING
                    && scriptClass.getInitializingThread() != Thread.currentThread()) {
                try {
                    scriptClass.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Interrupted while initializing class "
                            + scriptClass.getQualifiedName(), e);
                }
            }
            int state = scriptClass.getInitState();
            if (state == ScriptClass.INITIALIZED) {
                return;
            }
            if (state == ScriptClass.ERRONEOUS) {
                throw new NoClassDefFoundError(
                        "Could not initialize class " + scriptClass.getQualifiedName());
            }
            if (state == ScriptClass.INITIALIZING) {
                // Re-entrant call from the same thread.
                return;
            }
            scriptClass.setInitState(ScriptClass.INITIALIZING);
            scriptClass.setInitializingThread(Thread.currentThread());
        }

        boolean success = false;
        try {
            if (scriptClass.getSuperClass() != null) {
                initializeClass(scriptClass.getSuperClass());
            }

            // Phase 1: defaults for every static field (Java: defaults are set before
            // any initializer runs).
            for (ScriptField field : scriptClass.getFields().values()) {
                if (field.isStatic()) {
                    String fieldKey = staticFieldKey(scriptClass, field.getName());
                    if (!interpreter.getGlobalEnv().hasVariable(fieldKey)) {
                        // Values registered programmatically (registerStaticField) are
                        // the initial value; otherwise use the Java default.
                        Object initial = scriptClass.getStaticFieldValues()
                                .containsKey(field.getName())
                                        ? scriptClass.getStaticFieldValues().get(field.getName())
                                        : getDefaultValue(field.getType());
                        interpreter.getGlobalEnv().defineVariable(fieldKey, initial);
                    }
                }
            }

            // Phase 2: field initializers and static blocks in textual order.
            List<Object> orderedMembers = orderedStaticMembers(scriptClass);
            java.util.Set<InitializerBlock> executedBlocks =
                    java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (Object member : orderedMembers) {
                if (member instanceof FieldDeclaration) {
                    initializeStaticField(scriptClass, (FieldDeclaration) member);
                } else if (member instanceof InitializerBlock) {
                    executedBlocks.add((InitializerBlock) member);
                    runInitializerBlock(scriptClass, (InitializerBlock) member);
                }
            }

            // Programmatically registered static blocks that are not part of the AST
            // declaration still run (once).
            for (InitializerBlock init : scriptClass.getStaticInitializers()) {
                if (!executedBlocks.contains(init)) {
                    runInitializerBlock(scriptClass, init);
                }
            }
            success = true;
        } finally {
            synchronized (scriptClass) {
                scriptClass.setInitializingThread(null);
                // A failed initialization is erroneous: later active uses must throw
                // NoClassDefFoundError instead of observing half-initialized fields.
                scriptClass.setInitState(success ? ScriptClass.INITIALIZED
                        : ScriptClass.ERRONEOUS);
                scriptClass.notifyAll();
            }
        }
    }

    private String staticFieldKey(ScriptClass scriptClass, String fieldName) {
        return scriptClass.staticFieldKey(fieldName);
    }

    private void initializeStaticField(ScriptClass scriptClass, FieldDeclaration declaration) {
        ScriptField field = scriptClass.getFields().get(declaration.getName());
        if (field == null || !field.isStatic()) {
            return;
        }
        if (declaration.getInitializer() == null) {
            // No source initializer: a programmatically registered value (if any) is
            // already in place from phase 1.
            return;
        }
        String fieldKey = staticFieldKey(scriptClass, field.getName());
        Environment previous = interpreter.getCurrentEnv();
        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());
        interpreter.getCurrentEnv().setCurrentClass(scriptClass);
        try {
            Object value = declaration.getInitializer().accept(interpreter.getExpressionEvaluator());
            value = convertArrayInitializer(field.getType(), value);
            value = ValueConversions.coerce(value, field.getType());
            interpreter.getGlobalEnv().defineVariable(fieldKey, value);
        } finally {
            interpreter.setCurrentEnv(previous);
        }
    }

    private void runInitializerBlock(ScriptClass scriptClass, InitializerBlock init) {
        Environment previous = interpreter.getCurrentEnv();
        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());
        interpreter.getCurrentEnv().setCurrentClass(scriptClass);
        try {
            init.accept(interpreter.getStatementExecutor());
        } finally {
            interpreter.setCurrentEnv(previous);
        }
    }

    /**
     * Merges static fields and static initializer blocks by source position so that
     * initialization order matches the class body.
     */
    private List<Object> orderedStaticMembers(ScriptClass scriptClass) {
        List<Object> members = new ArrayList<>();
        TypeDeclaration astNode = scriptClass.getAstNode();
        if (astNode instanceof ClassDeclaration) {
            ClassDeclaration declaration = (ClassDeclaration) astNode;
            collectStaticMembers(members, declaration.getFields(), declaration.getInitializers());
        } else if (astNode instanceof EnumDeclaration) {
            EnumDeclaration declaration = (EnumDeclaration) astNode;
            collectStaticMembers(members, declaration.getFields(), declaration.getInitializers());
        } else if (astNode instanceof InterfaceDeclaration) {
            // Interface constants are implicitly public static final and are
            // initialized in declaration order.
            for (FieldDeclaration constant : ((InterfaceDeclaration) astNode).getConstants()) {
                if (constant.getInitializer() != null) {
                    members.add(constant);
                }
            }
        } else if (astNode instanceof RecordDeclaration) {
            RecordDeclaration declaration = (RecordDeclaration) astNode;
            collectStaticMembers(members, declaration.getStaticFields(),
                    declaration.getInitializers());
        }
        // Same-line members keep source order via the column tiebreaker.
        members.sort(Comparator
                .comparingInt((Object member) -> ((ASTNode) member).getLine())
                .thenComparingInt(member -> ((ASTNode) member).getColumn()));
        return members;
    }

    private void collectStaticMembers(List<Object> members, List<FieldDeclaration> fields,
                                      List<InitializerBlock> initializers) {
        for (FieldDeclaration field : fields) {
            if ((field.getModifiers() & Modifier.STATIC) != 0 && field.getInitializer() != null) {
                members.add(field);
            }
        }
        for (InitializerBlock block : initializers) {
            if (block.isStatic()) {
                members.add(block);
            }
        }
    }

    /**
     * Converts an array initializer value ({@code Object[]} from the parser) into a
     * properly typed array matching the declared field type.
     */
    Object convertArrayInitializer(cn.langlang.javanter.ast.type.Type type, Object value) {
        if (type == null || value == null || type.getArrayDimensions() == 0) {
            return value;
        }
        Class<?> component = TypeConstants.getPrimitiveClass(type.getName());
        if (component == null) {
            component = Object.class;
        }
        Class<?> arrayType = java.lang.reflect.Array
                .newInstance(component, new int[type.getArrayDimensions()]).getClass();
        return cn.langlang.javanter.runtime.TypeConverter.convertToArray(value, arrayType);
    }

    private Object getDefaultValue(cn.langlang.javanter.ast.type.Type type) {
        if (type == null) return null;
        return TypeConstants.getDefaultValue(type.getName());
    }

    /** First declared class with a main method (the entry point). */
    public String detectMainClass(cn.langlang.javanter.ast.misc.CompilationUnit unit) {
        for (cn.langlang.javanter.ast.declaration.TypeDeclaration type
                : unit.getTypeDeclarations()) {
            if (type instanceof ClassDeclaration && findMainMethod(type.getName()) != null) {
                return type.getName();
            }
        }
        return null;
    }

    public ScriptMethod findMainMethod(String className) {
        ScriptClass scriptClass = interpreter.getGlobalEnvironment().getClass(className);
        if (scriptClass == null) return null;

        List<ScriptMethod> methods = scriptClass.getMethods("main");
        for (ScriptMethod method : methods) {
            if (method.isStatic() && method.getParameters().size() == 1) {
                Type paramType = method.getParameters().get(0).getType();
                String typeName = paramType.getName();
                if ((typeName.equals(TypeConstants.STRING)
                        || typeName.equals(TypeConstants.STRING_QUALIFIED))
                        && paramType.getArrayDimensions() == 1) {
                    return method;
                }
            }
        }
        return null;
    }
    // ------------------------------------------------------------------
    // Instance-side class lifecycle
    // ------------------------------------------------------------------

    /**
     * Initializes instance members of the whole hierarchy, superclasses first. Used
     * by anonymous-class construction, where the hierarchy is not walked by the
     * normal constructor chain.
     */
    public void initializeInstanceMembersIncludingSupers(ScriptClass scriptClass,
                                                         RuntimeObject instance) {
        if (scriptClass.getSuperClass() != null) {
            initializeInstanceMembersIncludingSupers(scriptClass.getSuperClass(), instance);
        }
        initializeInstanceMembers(scriptClass, instance);
    }

    /**
     * Initializes the instance fields and instance initializer blocks declared by
     * {@code scriptClass}, in source order, with {@code this} bound.
     *
     * <p>Java semantics implemented here:</p>
     * <ul>
     *   <li>primitive fields without an initializer get their default value
     *       ({@code 0}/{@code false}/{@code '\0'}) instead of {@code null};</li>
     *   <li>field initializers and instance initializer blocks run in textual order;</li>
     *   <li>an initializer can call instance methods because {@code this} is bound.</li>
     * </ul>
     */
    public void initializeInstanceMembers(ScriptClass scriptClass, RuntimeObject instance) {
        Environment previous = interpreter.getCurrentEnv();
        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());
        interpreter.getCurrentEnv().setThisObject(instance);
        interpreter.getCurrentEnv().setCurrentClass(scriptClass);

        try {
            List<Object> members = orderedInstanceMembers(scriptClass);
            if (members.isEmpty()) {
                // Classes without a declaration AST (programmatically created): all
                // fields first, then the registered initializer blocks.
                initializeDeclaredFields(scriptClass, instance);
                runDeclaredInstanceInitializers(scriptClass, instance);
                return;
            }
            for (Object member : members) {
                if (member instanceof FieldDeclaration) {
                    initializeInstanceField(scriptClass, instance, (FieldDeclaration) member);
                } else if (member instanceof BlockStatement) {
                    ((BlockStatement) member).accept(interpreter.getStatementExecutor());
                }
            }
        } finally {
            interpreter.setCurrentEnv(previous);
        }
    }

    /**
     * Merges non-static fields and instance initializer blocks by source position so
     * that initialization order matches the class body.
     */
    private List<Object> orderedInstanceMembers(ScriptClass scriptClass) {
        List<Object> members = new ArrayList<>();
        if (!scriptClass.getInstanceMemberOrder().isEmpty()) {
            // Anonymous classes: the declaration list is already source-ordered.
            for (cn.langlang.javanter.ast.base.ASTNode member
                    : scriptClass.getInstanceMemberOrder()) {
                if (member instanceof FieldDeclaration) {
                    FieldDeclaration field = (FieldDeclaration) member;
                    if ((field.getModifiers() & Modifier.STATIC) == 0) {
                        members.add(field);
                    }
                } else if (member instanceof InitializerBlock) {
                    InitializerBlock block = (InitializerBlock) member;
                    if (!block.isStatic()) {
                        members.add(block.getBody());
                    }
                }
            }
            return members;
        }
        if (scriptClass.getAstNode() instanceof ClassDeclaration) {
            ClassDeclaration declaration = (ClassDeclaration) scriptClass.getAstNode();
            for (FieldDeclaration field : declaration.getFields()) {
                if ((field.getModifiers() & Modifier.STATIC) == 0) {
                    members.add(field);
                }
            }
            for (InitializerBlock block : declaration.getInitializers()) {
                if (!block.isStatic()) {
                    members.add(block.getBody());
                }
            }
            if (!members.isEmpty()) {
                members.sort(Comparator.comparingInt(member -> ((ASTNode) member).getLine()));
            }
        }
        return members;
    }

    private void initializeInstanceField(ScriptClass scriptClass, RuntimeObject instance,
                                         FieldDeclaration declaration) {
        ScriptField field = scriptClass.getFields().get(declaration.getName());
        if (field == null || field.isStatic()) {
            return;
        }
        Object value;
        if (declaration.getInitializer() != null) {
            value = declaration.getInitializer().accept(interpreter.getExpressionEvaluator());
            value = convertArrayInitializer(field.getType(), value);
            value = ValueConversions.coerce(value, field.getType());
        } else {
            value = TypeConstants.getDefaultValue(
                    field.getType() != null ? field.getType().getName() : null);
        }
        instance.setField(field.getName(), value);
    }

    /**
     * Initializes only the instance fields declared directly by {@code scriptClass}
     * (does not recurse into superclasses). Used by the object construction path,
     * where the hierarchy is walked explicitly.
     */
    private void initializeDeclaredFields(ScriptClass scriptClass, RuntimeObject instance) {
        for (ScriptField field : scriptClass.getFields().values()) {
            if (!field.isStatic()) {
                Object value;
                if (field.getInitializer() != null) {
                    value = field.getInitializer().accept(interpreter.getExpressionEvaluator());
                    value = convertArrayInitializer(field.getType(), value);
                    value = ValueConversions.coerce(value, field.getType());
                } else {
                    value = TypeConstants.getDefaultValue(
                            field.getType() != null ? field.getType().getName() : null);
                }
                instance.setField(field.getName(), value);
            }
        }
    }

    /**
     * Runs only the instance initializer blocks declared directly by
     * {@code scriptClass} (does not recurse into superclasses).
     */
    private void runDeclaredInstanceInitializers(ScriptClass scriptClass, RuntimeObject instance) {
        Environment previous = interpreter.getCurrentEnv();
        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());
        interpreter.getCurrentEnv().setThisObject(instance);
        interpreter.getCurrentEnv().setCurrentClass(scriptClass);

        try {
            for (InitializerBlock init : scriptClass.getInstanceInitializers()) {
                init.accept(interpreter.getStatementExecutor());
            }
        } finally {
            interpreter.setCurrentEnv(previous);
        }
    }

}
