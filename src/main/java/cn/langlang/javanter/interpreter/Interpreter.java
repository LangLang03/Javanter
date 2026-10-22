package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.runtime.ExecutionContext;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.type.*;
import cn.langlang.javanter.runtime.exception.*;
import cn.langlang.javanter.interpreter.evaluator.ExpressionEvaluator;
import cn.langlang.javanter.interpreter.executor.DeclarationExecutor;
import cn.langlang.javanter.interpreter.executor.StatementExecutor;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.nativesupport.StandardLibrary;
import java.util.*;
import java.util.function.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Core interpreter engine that executes Java code represented as an Abstract Syntax Tree (AST).
 *
 * <p>This class implements the {@link ASTVisitor} interface to traverse and evaluate
 * Java AST nodes. It coordinates between different components:</p>
 * <ul>
 *   <li>{@link DeclarationExecutor} - Handles class, method, field declarations</li>
 *   <li>{@link StatementExecutor} - Executes statements and control flow</li>
 *   <li>{@link ExpressionEvaluator} - Evaluates expressions to values</li>
 *   <li>{@link StandardLibrary} - Provides native Java method implementations</li>
 * </ul>
 *
 * <p>The interpreter maintains:</p>
 * <ul>
 *   <li>A global environment ({@link Environment}) for variables and classes</li>
 *   <li>A thread-local current environment for method scopes</li>
 *   <li>A call stack for exception handling and stack traces</li>
 *   <li>Loaded classes registry for reuse</li>
 * </ul>
 *
 * <p>Key execution phases:</p>
 * <ol>
 *   <li><b>Lexing</b> - Source code to tokens (handled by {@link cn.langlang.javanter.lexer.Lexer})</li>
 *   <li><b>Parsing</b> - Tokens to AST (handled by {@link cn.langlang.javanter.parser.Parser})</li>
 *   <li><b>Declaration</b> - Register classes, methods, fields in environment</li>
 *   <li><b>Initialization</b> - Execute static initializers and field initializers</li>
 *   <li><b>Execution</b> - Run main method statements</li>
 * </ol>
 *
 * @see ASTVisitor
 * @see Environment
 * @see ExecutionContext
 * @author Javanter Development Team
 */
public class Interpreter extends AbstractASTVisitor<Object> implements ExecutionEngine {
    private static final Logger LOGGER = Logger.getLogger(Interpreter.class.getName());

    private final Environment globalEnv;
    private final ThreadLocal<Environment> currentEnvHolder;
    private final Map<String, ScriptClass> loadedClasses;
    private final StandardLibrary stdLib;
    private final List<cn.langlang.javanter.annotation.AnnotationProcessor> annotationProcessors;
    private final ThreadLocal<List<InterpreterStackTraceElement>> callStack;
    private String currentFileName;
    private String currentPackage = "";
    /** First declared class that has a main method (used as the entry point). */
    private String detectedMainClass;
    /** Locals of the synthesized Script.main wrapper, for executeScript(). */
    private final ThreadLocal<Map<String, Object>> lastScriptVariables = new ThreadLocal<>();
    /**
     * Qualified-name prefix used while a nested type is being registered. Nested
     * types are registered under {@code Outer.Inner}, never under their bare simple
     * name, matching Java's scoping rules.
     */
    private String nestedRegistrationPrefix;

    private final DeclarationExecutor declarationExecutor;
    private final StatementExecutor statementExecutor;
    private final ExpressionEvaluator expressionEvaluator;
    private final ClassInitializer classInitializer;

    /**
     * Constructs a new Interpreter instance.
     * Initializes the global environment, sub-executors, standard library,
     * and registers built-in classes.
     *
     * <p>The constructor sets up thread-local storage for environment management,
     * initializes the standard library, and creates the declaration/statement
     * executors and expression evaluator.</p>
     */
    public Interpreter() {
        RuntimeObject.setCurrentContext(this);
        this.globalEnv = new Environment();
        this.currentEnvHolder = new ThreadLocal<>();
        this.currentEnvHolder.set(globalEnv);
        this.loadedClasses = new HashMap<>();
        this.stdLib = new StandardLibrary(this);
        this.annotationProcessors = new ArrayList<>();
        this.callStack = new ThreadLocal<>();
        this.currentFileName = null;

        this.declarationExecutor = new DeclarationExecutor(this);
        this.statementExecutor = new StatementExecutor(this);
        this.expressionEvaluator = new ExpressionEvaluator(this);
        this.classInitializer = new ClassInitializer(this);

        initializeBuiltInClasses();
    }

    public DeclarationExecutor getDeclarationExecutor() { return declarationExecutor; }
    public StatementExecutor getStatementExecutor() { return statementExecutor; }
    public ExpressionEvaluator getExpressionEvaluator() { return expressionEvaluator; }

    @Override
    public Environment getCurrentEnv() {
        Environment env = currentEnvHolder.get();
        return env != null ? env : globalEnv;
    }

    @Override
    public void setCurrentEnv(Environment env) {
        currentEnvHolder.set(env);
    }

    @Override
    public Environment getGlobalEnv() {
        return globalEnv;
    }

    public void setCurrentFileName(String fileName) {
        this.currentFileName = fileName;
    }

    public String getCurrentFileName() {
        return currentFileName;
    }

    public String getCurrentPackage() {
        return currentPackage;
    }

    /**
     * Qualifies a simple class name with the package currently being interpreted, or
     * with the enclosing type while a nested type is being registered.
     * Script classes without a package declaration keep their simple name.
     */
    public String qualifyClassName(String simpleName) {
        if (nestedRegistrationPrefix != null) {
            return nestedRegistrationPrefix + "." + simpleName;
        }
        if (currentPackage == null || currentPackage.isEmpty()) {
            return simpleName;
        }
        return currentPackage + "." + simpleName;
    }

    /**
     * Starts registering a nested type: while active, {@link #qualifyClassName}
     * resolves names against the enclosing type and declarations must not expose
     * their bare simple name in the global scope.
     *
     * @return the previous prefix, to be passed back to {@link #endNestedRegistration}
     */
    public String beginNestedRegistration(String enclosingQualifiedName) {
        String previous = nestedRegistrationPrefix;
        nestedRegistrationPrefix = enclosingQualifiedName;
        return previous;
    }

    public void endNestedRegistration(String previousPrefix) {
        nestedRegistrationPrefix = previousPrefix;
    }

    /** True while declarations are being registered as nested types. */
    public boolean isNestedRegistration() {
        return nestedRegistrationPrefix != null;
    }

    public void pushCallStack(String className, String methodName, int lineNumber) {
        List<InterpreterStackTraceElement> stack = callStack.get();
        if (stack == null) {
            stack = new ArrayList<>();
            callStack.set(stack);
        }
        stack.add(new InterpreterStackTraceElement(className, methodName, currentFileName, lineNumber));
    }

    public void popCallStack() {
        List<InterpreterStackTraceElement> stack = callStack.get();
        if (stack != null && !stack.isEmpty()) {
            stack.remove(stack.size() - 1);
        }
    }

    public List<InterpreterStackTraceElement> getCallStack() {
        List<InterpreterStackTraceElement> stack = callStack.get();
        return stack != null ? new ArrayList<>(stack) : new ArrayList<>();
    }

    @Override
    public InterpreterException createException(String message) {
        InterpreterException ex = new InterpreterException(message);
        List<InterpreterStackTraceElement> stack = getCallStack();
        // addStackTraceElement() prepends, so iterating from the outermost frame to
        // the innermost one produces the JVM order (most recent call first).
        for (int i = 0; i < stack.size(); i++) {
            ex.addStackTraceElement(stack.get(i));
        }
        return ex;
    }

    @Override
    public InterpreterException createException(String message, Throwable cause) {
        InterpreterException ex = new InterpreterException(message, cause);
        List<InterpreterStackTraceElement> stack = getCallStack();
        for (int i = 0; i < stack.size(); i++) {
            ex.addStackTraceElement(stack.get(i));
        }
        return ex;
    }

    public void addAnnotationProcessor(cn.langlang.javanter.annotation.AnnotationProcessor processor) {
        annotationProcessors.add(processor);
    }

    public List<cn.langlang.javanter.annotation.AnnotationProcessor> getAnnotationProcessors() {
        return annotationProcessors;
    }

    public Environment getGlobalEnvironment() {
        return globalEnv;
    }

    public Map<String, ScriptClass> getLoadedClasses() {
        return loadedClasses;
    }

    public StandardLibrary getStdLib() {
        return stdLib;
    }

    private void initializeBuiltInClasses() {
        stdLib.initializeStandardClasses(globalEnv);
    }

    public Object interpret(CompilationUnit unit) {
        return visitCompilationUnit(unit);
    }

    public void interpretDeclarations(CompilationUnit unit) {
        if (unit.getPackageDeclaration() != null) {
            visitPackageDeclaration(unit.getPackageDeclaration());
        }
        for (ImportDeclaration imp : unit.getImports()) {
            visitImportDeclaration(imp);
        }

        detectedMainClass = null;
        for (TypeDeclaration type : unit.getTypeDeclarations()) {
            type.accept(declarationExecutor);
        }
        detectedMainClass = classInitializer.detectMainClass(unit);
    }

    public String getDetectedMainClass() {
        return detectedMainClass;
    }

    /** Locals captured from the last synthesized Script.main execution. */
    public Map<String, Object> takeScriptVariables() {
        Map<String, Object> variables = lastScriptVariables.get();
        lastScriptVariables.remove();
        return variables != null ? variables : Collections.emptyMap();
    }

    public Object invokeStaticMethod(ScriptClass scriptClass, String methodName, List<Object> args) {
        // Java initializes a class before its first active use (static method call).
        initializeClass(scriptClass);
        ScriptMethod method = scriptClass.getMethod(methodName, args);
        if (method != null) {
            return invokeMethod(null, method, args);
        }
        throw new RuntimeException("Static method not found: " + methodName);
    }

    @Override
    public Object visitCompilationUnit(CompilationUnit node) {
        if (node.getPackageDeclaration() != null) {
            visitPackageDeclaration(node.getPackageDeclaration());
        }

        for (ImportDeclaration imp : node.getImports()) {
            visitImportDeclaration(imp);
        }

        for (TypeDeclaration type : node.getTypeDeclarations()) {
            type.accept(declarationExecutor);
        }

        ScriptClass mainClass = null;
        for (TypeDeclaration type : node.getTypeDeclarations()) {
            if (type instanceof ClassDeclaration) {
                ClassDeclaration classDecl = (ClassDeclaration) type;
                ScriptMethod mainMethod = findMainMethod(classDecl.getName());
                if (mainMethod != null) {
                    mainClass = globalEnv.getClass(classDecl.getName());
                    break;
                }
            }
        }

        if (mainClass != null) {
            initializeClass(mainClass);

            ScriptMethod mainMethod = findMainMethod(mainClass.getName());
            if (mainMethod != null) {
                return invokeMethod(null, mainMethod, Arrays.asList(new Object[0]));
            }
        }

        return null;
    }

    /**
     * Initializes a class by executing its static initializers and static field initializers.
     *
     * <p>Class initialization follows Java semantics:</p>
     * <ol>
     *   <li>If the class is already initialized, return immediately</li>
     *   <li>First initialize the superclass (if any)</li>
     *   <li>Execute static field initializers in declaration order</li>
     *   <li>Execute static initializer blocks in source order</li>
     *   <li>Mark the class as initialized</li>
     * </ol>
     *
     * <p>Static fields are stored in the global environment using the pattern
     * {@code "ClassName.fieldName"} for access.</p>
     *
     * @param scriptClass The class to initialize
     */
    public void initializeClass(ScriptClass scriptClass) {
        classInitializer.initializeClass(scriptClass);
    }

    @Override
    public Object instantiate(ScriptClass scriptClass, List<Object> args) {
        return expressionEvaluator.instantiateObject(scriptClass,
                args != null ? args : Collections.emptyList());
    }

    @Override
    public Object invokeMethodReference(
            cn.langlang.javanter.ast.expression.MethodReferenceExpression methodRef,
            List<Object> args) {
        return stdLib.invokeMethodReference(methodRef, args);
    }

    /**
     * Enters a constructor/method context: new environment, {@code this}, current
     * class and parameter bindings. Returns the previous environment for restore.
     */
    public Environment pushMethodEnvironment(RuntimeObject target, ScriptMethod method,
                                             List<Object> args) {
        Environment previous = getCurrentEnv();
        setCurrentEnv(new Environment(globalEnv));
        if (target != null) {
            getCurrentEnv().setThisObject(target);
            for (Map.Entry<String, Object> entry : target.getCapturedVariables().entrySet()) {
                getCurrentEnv().defineVariable(entry.getKey(), entry.getValue());
            }
        }
        getCurrentEnv().setCurrentClass(method.getDeclaringClass());
        bindParameters(method, args != null ? args : Collections.emptyList());
        return previous;
    }

    public void popMethodEnvironment(Environment previous) {
        setCurrentEnv(previous);
    }

    /** Binds method arguments to parameter names (including varargs packing). */
    public void bindParameters(ScriptMethod method, List<Object> args) {
        List<ParameterDeclaration> params = method.getParameters();
        if (method.isVarArgs() && !params.isEmpty()) {
            int fixedCount = params.size() - 1;
            for (int i = 0; i < fixedCount && i < args.size(); i++) {
                bindParameter(params.get(i), args.get(i));
            }
            String varArgsName = params.get(fixedCount).getName();
            getCurrentEnv().defineVariable(varArgsName,
                    TypeConverter.packVarArgs(params.get(fixedCount).getType(), args, fixedCount));
        } else {
            for (int i = 0; i < args.size(); i++) {
                if (i < params.size()) {
                    bindParameter(params.get(i), args.get(i));
                } else {
                    String paramName = !params.isEmpty()
                            ? params.get(params.size() - 1).getName() + "_" + (i - params.size() + 1)
                            : "arg" + i;
                    getCurrentEnv().defineVariable(paramName, args.get(i));
                }
            }
        }
    }

    /**
     * Binds one declared parameter, widening/boxing the argument to the declared
     * type and remembering that type so later assignments keep the same width.
     */
    private void bindParameter(ParameterDeclaration parameter, Object argument) {
        Type parameterType = parameter.getType();
        getCurrentEnv().defineVariable(parameter.getName(),
                ValueConversions.coerce(argument, parameterType),
                parameterType != null ? parameterType.getName() : null);
    }

    /**
     * Executes a constructor body, optionally skipping its leading explicit
     * {@code this(...)}/{@code super(...)} invocation (already handled by the
     * construction chain).
     */
    public Object executeConstructorBody(RuntimeObject instance, ScriptMethod constructor,
                                         List<Object> args, boolean skipFirstStatement) {
        pushCallStack(constructor.getDeclaringClass() != null
                ? constructor.getDeclaringClass().getName() : "Unknown", constructor.getName(), 0);
        Environment previous = pushMethodEnvironment(instance, constructor, args);
        try {
            BlockStatement body = constructor.getBody();
            if (body != null) {
                boolean first = true;
                for (Statement statement : body.getStatements()) {
                    if (skipFirstStatement && first) {
                        first = false;
                        continue;
                    }
                    first = false;
                    statement.accept(statementExecutor);
                }
            }
            return null;
        } catch (ReturnException e) {
            return e.getValue();
        } finally {
            popMethodEnvironment(previous);
            popCallStack();
        }
    }

    public ScriptMethod findMainMethod(String className) {
        return classInitializer.findMainMethod(className);
    }

    @Override
    public Object visitPackageDeclaration(PackageDeclaration node) {
        this.currentPackage = node.getName() != null ? node.getName() : "";
        return null;
    }

    @Override
    public Object visitImportDeclaration(ImportDeclaration node) {
        String importName = node.getName();
        boolean isStatic = node.isStatic();
        boolean isAsterisk = node.isAsterisk();

        if (isStatic && !isAsterisk) {
            int lastDot = importName.lastIndexOf('.');
            if (lastDot > 0) {
                String memberName = importName.substring(lastDot + 1);
                Object staticMember = stdLib.resolveStaticImport(memberName);
                if (staticMember != null) {
                    getCurrentEnv().defineVariable(memberName, staticMember);
                }
            }
        } else if (isStatic && isAsterisk) {
            String[] mathFunctions = {"sqrt", "pow", "abs", "max", "min", "sin", "cos", "tan",
                                      "log", "exp", "floor", "ceil", "round", "random"};
            for (String func : mathFunctions) {
                Object staticMember = stdLib.resolveStaticImport(func);
                if (staticMember != null) {
                    getCurrentEnv().defineVariable(func, staticMember);
                }
            }
            getCurrentEnv().defineVariable("PI", Math.PI);
            getCurrentEnv().defineVariable("E", Math.E);
        } else if (!isStatic && !isAsterisk) {
            int lastDot = importName.lastIndexOf('.');
            if (lastDot > 0) {
                String simpleName = importName.substring(lastDot + 1);
                try {
                    Class<?> clazz = cn.langlang.javanter.runtime.ClassLoading.loadClass(importName);
                    if (getCurrentEnv().hasVariable(simpleName)) {
                        Object existing = getCurrentEnv().getVariable(simpleName);
                        if (existing != clazz && !(existing instanceof StandardLibrary.SystemHolder) &&
                            !(existing instanceof Map) && !isCompatibleImport(existing, clazz)) {
                            throw new RuntimeException("Import conflict: '" + simpleName + "' is already defined");
                        }
                    }
                    getCurrentEnv().defineVariable(simpleName, clazz);
                } catch (ClassNotFoundException e) {
                    throw new RuntimeException("Cannot find class: '" + importName + "'");
                }
            }
        } else if (!isStatic && isAsterisk) {
            registerPackageClasses(importName);
        }

        return null;
    }

    /**
     * Registers all classes in a package to the current environment.
     *
     * <p>This method handles wildcard imports (e.g., {@code import java.util.*;})
     * by discovering and registering all classes in the specified package.</p>
     *
     * <p>Class discovery is performed differently based on the runtime:</p>
     * <ul>
     *   <li><b>JVM</b> - Scans classpath directories and JAR files</li>
     *   <li><b>Android</b> - Uses Dalvik DexFile APIs to scan APK dex files</li>
     * </ul>
     *
     * <p>Security considerations:</p>
     * <ul>
     *   <li>Path traversal attacks are prevented by canonical path validation</li>
     *   <li>Invalid class names are filtered out</li>
     *   <li>Individual class loading errors are logged but don't stop the process</li>
     * </ul>
     *
     * @param packageName The package name (may end with ".*" for wildcard)
     */
    private void registerPackageClasses(String packageName) {
        String normalizedName = packageName.endsWith(".*") ?
            packageName.substring(0, packageName.length() - 2) : packageName;

        // Class discovery lives in ClassPathScanner; registration stays here because
        // it binds the discovered classes to the interpreter environment.
        Set<String> classNames = ClassPathScanner.findClasses(normalizedName);

        for (String className : classNames) {
            try {
                String fullName = normalizedName + "." + className;
                Class<?> clazz = cn.langlang.javanter.runtime.ClassLoading.loadClass(fullName);
                getCurrentEnv().defineVariable(className, clazz);
            } catch (ClassNotFoundException e) {
                LOGGER.log(Level.FINE, "Class not found during package registration: " + normalizedName + "." + className, e);
            } catch (NoClassDefFoundError e) {
                LOGGER.log(Level.WARNING, "NoClassDefFoundError during package registration: " + normalizedName + "." + className, e);
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Unexpected error during package registration: " + normalizedName + "." + className, e);
            }
        }
    }

    private boolean isCompatibleImport(Object existing, Class<?> newClass) {
        if (existing instanceof Class) {
            return existing.equals(newClass);
        }
        if (existing instanceof ScriptClass) {
            return ((ScriptClass) existing).getQualifiedName().equals(newClass.getName());
        }
        return false;
    }

    /** Resolves a host class by name for type positions (imports, FQCN, JDK). */
    public Class<?> resolveHostClass(String name) {
        return cn.langlang.javanter.runtime.ClassLoading.resolveHostClass(name, getCurrentEnv());
    }

    @Override
    public ScriptClass resolveClass(Type type) {
        String name = type.getName();

        if (name == null) {
            return null;
        }

        if (name.equals("int") || name.equals("long") || name.equals("short") ||
            name.equals("byte") || name.equals("char") || name.equals("boolean") ||
            name.equals("float") || name.equals("double") || name.equals("void")) {
            return null;
        }

        ScriptClass scriptClass = globalEnv.getClass(name);
        if (scriptClass == null) {
            scriptClass = stdLib.getStandardClass(name);
        }

        // Nested types: `Inner` and `Outer.Inner` resolve from the current class and
        // its enclosing chain (Java scoping). `getQualifiedName()` is used so that
        // nested types of nested types work too. During declaration registration the
        // environment has no current class yet, so the registration prefix is used as
        // the enclosing scope (e.g. an `extends`/`implements` clause naming a sibling
        // nested type).
        if (scriptClass == null) {
            ScriptClass current = getCurrentEnv().getCurrentClass();
            while (current != null && scriptClass == null) {
                ScriptClass nested = current.getNestedType(name);
                if (nested == null) {
                    nested = globalEnv.getClass(current.getQualifiedName() + "." + name);
                }
                scriptClass = nested;
                current = current.getEnclosingClass();
            }
        }
        if (scriptClass == null && nestedRegistrationPrefix != null) {
            String scope = nestedRegistrationPrefix;
            while (scope != null && scriptClass == null) {
                scriptClass = globalEnv.getClass(scope + "." + name);
                int lastDot = scope.lastIndexOf('.');
                scope = lastDot > 0 ? scope.substring(0, lastDot) : null;
            }
        }

        return scriptClass;
    }

    /**
     * Invokes a method on a target object with the given arguments.
     *
     * <p>This method handles multiple method invocation scenarios:</p>
     * <ul>
     *   <li><b>Native methods</b> - Direct invocation via their native implementation</li>
     *   <li><b>Static methods</b> - Class-level method calls</li>
     *   <li><b>Instance methods</b> - Object-level method calls with {@code this} binding</li>
     *   <li><b>Captured variables</b> - Variables captured from enclosing scopes in lambdas/closures</li>
     * </ul>
     *
     * <p>Before method execution, this method:</p>
     * <ol>
     *   <li>Creates a new environment scope by pushing onto the environment stack</li>
     *   <li>Sets up the {@code this} reference for instance methods</li>
     *   <li>Copies captured variables for lambda/closure support</li>
     *   <li>Binds method parameters to arguments</li>
     * </ol>
     *
     * <p>After method execution (in finally block):</p>
     * <ol>
     *   <li>Pops the environment back to the previous scope</li>
     *   <li>Pops the call stack</li>
     * </ol>
     *
     * <p>Return values are handled via {@link ReturnException} which is caught
     * and the value is extracted.</p>
     *
     * @param target The object to invoke the method on (null for static methods)
     * @param method The method to invoke
     * @param args The arguments to pass to the method
     * @return The return value of the method, or null for void methods
     * @throws InterpreterException if an error occurs during method execution
     */
    @Override
    public Object invokeMethod(Object target, ScriptMethod method, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : Collections.emptyList();

        // Native methods are executed without an environment of their own, but they
        // still deserve a stack frame so exceptions thrown inside them carry a trace.
        if (method.getNativeImplementation() != null) {
            String nativeClassName = method.getDeclaringClass() != null
                    ? method.getDeclaringClass().getName() : "Unknown";
            pushCallStack(nativeClassName, method.getName(), 0);
            try {
                // Explicit contract: target is passed separately, args hold only the
                // declared parameters (no more "args[0] is this" convention).
                return method.getNativeImplementation()
                        .apply(method.isStatic() ? null : target, effectiveArgs.toArray());
            } finally {
                popCallStack();
            }
        }

        if (target != null && !(target instanceof RuntimeObject)) {
            throw new RuntimeException("Cannot invoke script method '" + method.getName()
                    + "' on non-script object of type " + target.getClass().getName());
        }

        String className = method.getDeclaringClass() != null ? method.getDeclaringClass().getName() : "Unknown";
        int lineNumber = method.getBody() != null ? method.getBody().getLine() : 0;
        pushCallStack(className, method.getName(), lineNumber);

        Environment previous = getCurrentEnv();
        // A method body must not see the caller's local variables (Java scoping).
        // Captured variables for closures are copied explicitly below.
        setCurrentEnv(new Environment(globalEnv));

        try {
            if (target != null) {
                getCurrentEnv().setThisObject((RuntimeObject) target);

                if (((RuntimeObject) target).hasCapturedVariable("this") || ((RuntimeObject) target).getCapturedVariables().size() > 0) {
                    for (Map.Entry<String, Object> entry : ((RuntimeObject) target).getCapturedVariables().entrySet()) {
                        getCurrentEnv().defineVariable(entry.getKey(), entry.getValue());
                    }
                }
            }
            getCurrentEnv().setCurrentClass(method.getDeclaringClass());

            bindParameters(method, effectiveArgs);

            if (method.getBody() != null) {
                method.getBody().accept(statementExecutor);
            }

            // executeScript() needs the variables declared by a synthesized script
            // wrapper; they live in this method scope and would be lost on return.
            if (method.isStatic() && "main".equals(method.getName())
                    && method.getDeclaringClass() != null
                    && "Script".equals(method.getDeclaringClass().getName())) {
                lastScriptVariables.set(new LinkedHashMap<>(getCurrentEnv().getLocalVariables()));
            }

            return null;
        } catch (ReturnException e) {
            return e.getValue();
        } catch (InterpreterException e) {
            throw e;
        } catch (RuntimeException e) {
            throw createException(e.getMessage(), e);
        } finally {
            setCurrentEnv(previous);
            popCallStack();
        }
    }

    /**
     * Executes the body of a synthesized {@code Script.main} wrapper and captures the
     * variables it declares (they live in a temporary scope and would otherwise be
     * lost when the method returns).
     */
    public void executeScriptMain(ScriptClass scriptClass, ScriptMethod main) {
        Environment previous = getCurrentEnv();
        Environment scope = new Environment(globalEnv);
        setCurrentEnv(scope);
        scope.setCurrentClass(scriptClass);
        try {
            for (Statement statement : main.getBody().getStatements()) {
                statement.accept(statementExecutor);
            }
        } catch (ReturnException e) {
            // `return;` in a script snippet: nothing to return.
        } finally {
            lastScriptVariables.set(new LinkedHashMap<>(scope.getLocalVariables()));
            setCurrentEnv(previous);
        }
    }

    @Override
    public Object evaluateExpression(Expression expr) {
        return expr.accept(expressionEvaluator);
    }

    @Override
    public Object executeStatement(Statement stmt) {
        return stmt.accept(statementExecutor);
    }

    public ScriptMethod findConstructor(ScriptClass scriptClass, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
        ScriptMethod bestMatch = null;
        int bestScore = -1;

        for (ScriptMethod constructor : scriptClass.getConstructors()) {
            // Use the same argument/parameter matching as method resolution so that
            // overloaded constructors such as Foo(int) / Foo(String) are distinguished.
            int score = scriptClass.matchScore(constructor, effectiveArgs);
            if (score > bestScore) {
                bestScore = score;
                bestMatch = constructor;
            }
        }

        return bestMatch;
    }

    public void initializeInstanceMembers(ScriptClass scriptClass, RuntimeObject instance) {
        classInitializer.initializeInstanceMembers(scriptClass, instance);
    }

    public void initializeInstanceMembersIncludingSupers(ScriptClass scriptClass,
                                                         RuntimeObject instance) {
        classInitializer.initializeInstanceMembersIncludingSupers(scriptClass, instance);
    }

    public boolean toBoolean(Object value) { return ValueConversions.toBoolean(value); }
    public int toInt(Object value) { return ValueConversions.toInt(value); }
    public long toLong(Object value) { return ValueConversions.toLong(value); }
    public float toFloat(Object value) { return ValueConversions.toFloat(value); }
    public double toDouble(Object value) { return ValueConversions.toDouble(value); }
    public char toChar(Object value) { return ValueConversions.toChar(value); }
    public byte toByte(Object value) { return ValueConversions.toByte(value); }
    public short toShort(Object value) { return ValueConversions.toShort(value); }
}
