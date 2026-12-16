package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.annotation.AbstractAnnotationProcessor;
import cn.langlang.javanter.ast.declaration.TypeDeclaration;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.MethodInvocationExpression;
import cn.langlang.javanter.language.CallBinding;
import cn.langlang.javanter.ast.misc.CompilationUnit;
import cn.langlang.javanter.ast.statement.Statement;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.evaluator.ExpressionEvaluator;
import cn.langlang.javanter.interpreter.executor.DeclarationExecutor;
import cn.langlang.javanter.interpreter.executor.StatementExecutor;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.runtime.ClassLoading;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.nativesupport.StandardLibrary;
import java.util.*;
import java.util.function.Supplier;

/** Composition root for one session. Public source parsing and entry selection live outside the VM. */
public final class Interpreter implements ExecutionEngine {
    private volatile Map<MethodInvocationExpression,CallBinding> bindings = Collections.emptyMap();
    public void linkCalls(Map<MethodInvocationExpression,CallBinding> selected) {
        if (selected.isEmpty()) return;
        var copy = new IdentityHashMap<>(bindings);
        copy.putAll(selected);
        bindings = copy;
    }
    public CallBinding binding(MethodInvocationExpression call) { return bindings.get(call); }

    private final Environment globals = Environment.root(this);
    private final ThreadLocal<Environment> active = new ThreadLocal<>();
    private final List<AbstractAnnotationProcessor> processors = new ArrayList<>();
    private final MethodCalls calls = new MethodCalls(this);
    private final Construction construction = new Construction(this, calls);
    private final ClassInitializer initializer = new ClassInitializer(this);
    private final StandardLibrary library = new StandardLibrary(this);
    private final ExpressionEvaluator expressions = new ExpressionEvaluator(this);
    private final StatementExecutor statements = new StatementExecutor(this, expressions.switches());

    public Interpreter() {
        library.initializeStandardClasses(globals);
    }

    public void addAnnotationProcessor(AbstractAnnotationProcessor processor) {
        processors.add(Objects.requireNonNull(processor));
    }

    public boolean supportsAnnotation(String name) {
        return processors.stream().anyMatch(processor -> processor.supportsAnnotation(name));
    }

    public Environment imports(CompilationUnit unit) {
        return Imports.bind(this, globals, unit.getImports(), processors);
    }

    public record Unit(String file, CompilationUnit tree) {}

    public List<ScriptClass> load(List<Unit> units) {
        return new SourceLinker(this, processors).load(units);
    }

    public Map<String, ScriptClass> load(CompilationUnit unit, String file) {
        var exports = new LinkedHashMap<String, ScriptClass>();
        for (var type : load(Collections.singletonList(new Unit(file, unit)))) {
            exports.put(type.getName(), type);
            collectTypes(type, exports);
        }
        return exports;
    }

    private static void collectTypes(ScriptClass type, Map<String, ScriptClass> exports) {
        exports.put(type.getQualifiedName(), type);
        for (var nested : type.getNestedTypes()) collectTypes(nested, exports);
    }

    public void declareLocal(TypeDeclaration declaration) {
        var owner = getCurrentEnv().getCurrentClass();
        // Never retain a live reference to the caller's changing locals as the type namespace.
        Environment symbols = scopeOf(owner).push();
        var types = DeclarationExecutor.declare(this, symbols, owner == null ? null : owner.sourceName(),
                "", Collections.singletonList(declaration), processors);
        types.forEach(getCurrentEnv()::defineClass);
    }

    @Override public Environment getGlobalEnv() { return globals; }
    public StandardLibrary getStdLib() { return library; }

    @Override
    public Environment getCurrentEnv() {
        Environment current = active.get();
        return current == null ? globals : current;
    }

    @Override
    public <T> T inScope(Environment scope, Supplier<T> work) {
        Environment previous = enterScope(scope);
        try {
            return work.get();
        } finally {
            exitScope(previous);
        }
    }

    /** Switch the active scope without allocating a capturing lambda on the call path. */
    Environment enterScope(Environment scope) {
        Environment previous = active.get();
        active.set(Objects.requireNonNull(scope));
        return previous;
    }

    void exitScope(Environment previous) {
        if (previous == null) active.remove();
        else active.set(previous);
    }

    Environment scopeOf(ScriptClass owner) {
        return owner == null || owner.getEnvironment() == null ? globals : owner.getEnvironment();
    }

    @Override
    public ScriptClass resolveClass(Type type) {
        String name = type.getName();
        if (name == null || TypeConstants.isPrimitiveType(name)) return null;
        Environment scope = getCurrentEnv();
        for (ScriptClass owner = scope.getCurrentClass(); owner != null; owner = owner.getEnclosingClass()) {
            ScriptClass nested = scope.getClass(owner.getQualifiedName() + "." + name);
            if (nested != null) return nested;
        }
        ScriptClass resolved = scope.getClass(name);
        if (resolved != null || !name.contains(".")) return resolved;
        // A package-qualified owner can also be referenced by its local spelling (Outer.Inner).
        int dot = name.indexOf('.');
        var outer = scope.getClass(name.substring(0, dot));
        return outer == null ? null : scope.getClass(outer.getQualifiedName() + name.substring(dot));
    }

    public Class<?> resolveHostClass(String name) {
        return ClassLoading.resolveHostClass(name, getCurrentEnv());
    }

    void executeInitializer(cn.langlang.javanter.ast.declaration.InitializerBlock block) {
        block.accept(statements);
    }

    @Override public Object evaluateExpression(Expression expression) { return expression.accept(expressions); }
    private volatile cn.langlang.javanter.debug.Debugger debugger;
    public void debug(cn.langlang.javanter.debug.Debugger value) { debugger = value; }
    public boolean debugging() { return debugger != null; }
    public <T> T snippet(String file, Environment locals, Supplier<T> work) {
        if (debugger == null) return inScope(locals,work);
        return calls.snippet(file, locals, work);
    }
    void finishedDebugRun() {
        var listener = debugger;
        if (listener != null) listener.finished();
    }
    @Override public Object executeStatement(Statement statement) {
        var listener = debugger;
        if (listener != null && statement.getToken() != null &&
                !(statement instanceof cn.langlang.javanter.ast.statement.BlockStatement)) {
            calls.before(listener,statement);
        }
        return statement.accept(statements);
    }
    @Override public boolean toBoolean(Object value) { return ValueConversions.toBoolean(value); }

    @Override
    public Object invokeMethod(Object target, ScriptMethod method, List<Object> args) {
        return calls.invoke(target, method, args == null ? Collections.emptyList() : args, 0);
    }

    /** Single-argument script call without a temporary argument list. */
    public Object invokeMethod(Object target, ScriptMethod method, Object arg) {
        return calls.invokeUnary(target, method, arg);
    }

    @Override
    public ScriptMethod findConstructor(ScriptClass type, List<Object> args) {
        return Construction.select(type, args == null ? Collections.emptyList() : args);
    }

    @Override
    public RuntimeObject instantiate(ScriptClass type, List<Object> args) {
        return construction.create(type, args == null ? Collections.emptyList() : args);
    }

    @Override public void initializeClass(ScriptClass type) { initializer.initializeClass(type); }

    public void initializeInstanceMembers(ScriptClass type, RuntimeObject instance) {
        initializer.initializeInstanceMembers(type, instance);
    }

    public void initializeInstanceMembersIncludingSupers(ScriptClass type, RuntimeObject instance) {
        initializer.initializeInstanceMembersIncludingSupers(type, instance);
    }

    @Override public InterpreterException createException(String message) { return calls.failure(message, null); }

    @Override
    public InterpreterException createException(String message, Throwable cause) {
        return calls.failure(message, cause);
    }
}
