package cn.langlang.javanter;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.exception.InterpreterStackTraceElement;
import cn.langlang.javanter.runtime.ExceptionConstants;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptClassBuilder;
import cn.langlang.javanter.runtime.model.ScriptField;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.runtime.nativesupport.MethodBuilder;
import cn.langlang.javanter.runtime.nativesupport.ReflectionInvoker;
import cn.langlang.javanter.runtime.nativesupport.ReflectionMatcher;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for model / infrastructure level defects reported in
 * {@code 问题.md}.
 */
public class CoreModelRegressionTest {

    private static ScriptClass newClass(String name) {
        return new ScriptClass(name, name, 0, null, new ArrayList<>(), null);
    }

    private static ScriptMethod newMethod(ScriptClass owner, String name, String... paramTypes) {
        List<cn.langlang.javanter.ast.declaration.ParameterDeclaration> params = new ArrayList<>();
        for (int i = 0; i < paramTypes.length; i++) {
            params.add(new cn.langlang.javanter.ast.declaration.ParameterDeclaration(
                null, 0, new Type(null, paramTypes[i], new ArrayList<>(), 0, new ArrayList<>()),
                "p" + i, false, new ArrayList<>()));
        }
        return new ScriptMethod(name, 0, new Type(null, "void", new ArrayList<>(), 0, new ArrayList<>()),
            params, false, null, owner, false, false);
    }

    // ---------- S2: ScriptClass identity is the qualified name ----------

    @Test
    public void testScriptClassEqualityByQualifiedName() {
        ScriptClass first = new ScriptClass("A", "p.A", 0, null, new ArrayList<>(), null);
        ScriptClass second = new ScriptClass("A", "p.A", 1, null, new ArrayList<>(), null);
        ScriptClass other = new ScriptClass("A", "q.A", 0, null, new ArrayList<>(), null);
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, other);
    }

    // ---------- S12: private access works across equivalent ScriptClass views ----------

    @Test
    public void testPrivateAccessAcrossEquivalentClassViews() {
        Interpreter interpreter = new Interpreter();
        Environment env = interpreter.getGlobalEnv();
        ScriptClass declaring = new ScriptClass("A", "p.A", 0, null, new ArrayList<>(), null);
        ScriptField field = new ScriptField("secret", 0,
            new Type(null, "int", new ArrayList<>(), 0, new ArrayList<>()), null, declaring);
        declaring.addField(field);

        ScriptClass copy = declaring.withTypeBindings(new LinkedHashMap<>());
        env.setCurrentClass(copy);
        assertDoesNotThrow(() -> AccessController.checkFieldAccess(field, declaring, env));
    }

    // ---------- S11: package-private is not visible across packages ----------

    @Test
    public void testPackagePrivateVisibilityAcrossPackages() {
        Interpreter interpreter = new Interpreter();
        Environment env = interpreter.getGlobalEnv();
        ScriptClass first = new ScriptClass("A", "p1.A", 0, null, new ArrayList<>(), null);
        ScriptField field = new ScriptField("pkgField", 0,
            new Type(null, "int", new ArrayList<>(), 0, new ArrayList<>()), null, first);
        first.addField(field);

        ScriptClass otherPackage = new ScriptClass("B", "p2.B", 0, null, new ArrayList<>(), null);
        env.setCurrentClass(otherPackage);
        assertThrows(RuntimeException.class,
            () -> AccessController.checkFieldAccess(field, first, env));

        ScriptClass samePackage = new ScriptClass("C", "p1.C", 0, null, new ArrayList<>(), null);
        env.setCurrentClass(samePackage);
        assertDoesNotThrow(() -> AccessController.checkFieldAccess(field, first, env));
    }

    // ---------- S14: method override detection uses full signatures ----------

    @Test
    public void testSuperOverloadWithDifferentParameterTypeIsNotOverridden() {
        ScriptClass parent = newClass("Parent");
        parent.addMethod(newMethod(parent, "foo", "String"));
        ScriptClass child = new ScriptClass("Child", "Child", 0, parent, new ArrayList<>(), null);
        child.addMethod(newMethod(child, "foo", "int"));

        List<ScriptMethod> methods = child.getMethods("foo");
        assertEquals(2, methods.size(),
            "both parent foo(String) and child foo(int) must be visible");
    }

    @Test
    public void testRealOverrideHidesSuperMethod() {
        ScriptClass parent = newClass("Parent");
        parent.addMethod(newMethod(parent, "foo", "String"));
        ScriptClass child = new ScriptClass("Child", "Child", 0, parent, new ArrayList<>(), null);
        child.addMethod(newMethod(child, "foo", "String"));

        assertEquals(1, child.getMethods("foo").size());
    }

    // ---------- S15/S16/S17: varargs matching ----------

    @Test
    public void testVarArgsMatching() {
        ScriptClass owner = newClass("Owner");
        List<cn.langlang.javanter.ast.declaration.ParameterDeclaration> params = new ArrayList<>();
        params.add(new cn.langlang.javanter.ast.declaration.ParameterDeclaration(
            null, 0, new Type(null, "int", new ArrayList<>(), 0, new ArrayList<>()),
            "nums", true, new ArrayList<>()));
        ScriptMethod varArgs = new ScriptMethod("sum", 0,
            new Type(null, "int", new ArrayList<>(), 0, new ArrayList<>()),
            params, true, null, owner, false, false);
        owner.addMethod(varArgs);

        assertNotNull(owner.getMethod("sum", List.of()), "zero args must match a varargs method");
        assertNotNull(owner.getMethod("sum", List.of(1, 2, 3)));
        assertNull(owner.getMethod("sum", List.of("x")),
            "string argument must not match int...");
    }

    @Test
    public void testVarArgsFixedParametersEnforced() {
        ScriptClass owner = newClass("Owner");
        List<cn.langlang.javanter.ast.declaration.ParameterDeclaration> params = new ArrayList<>();
        params.add(new cn.langlang.javanter.ast.declaration.ParameterDeclaration(
            null, 0, new Type(null, "String", new ArrayList<>(), 0, new ArrayList<>()),
            "required", false, new ArrayList<>()));
        params.add(new cn.langlang.javanter.ast.declaration.ParameterDeclaration(
            null, 0, new Type(null, "int", new ArrayList<>(), 0, new ArrayList<>()),
            "nums", true, new ArrayList<>()));
        ScriptMethod varArgs = new ScriptMethod("foo", 0,
            new Type(null, "void", new ArrayList<>(), 0, new ArrayList<>()),
            params, true, null, owner, false, false);
        owner.addMethod(varArgs);

        assertNull(owner.getMethod("foo", List.of()),
            "missing the fixed parameter must not match");
        assertNotNull(owner.getMethod("foo", List.of("a")));
        assertNotNull(owner.getMethod("foo", List.of("a", 1, 2)));
    }

    // ---------- S18/S19: generic copies are independent ----------

    @Test
    public void testScriptClassWithTypeBindingsIsIndependent() {
        ScriptClass original = newClass("Box");
        original.addMethod(newMethod(original, "get"));
        original.setPermittedSubtypes(new ArrayList<>());
        original.setTypeParameters(List.of(new TypeParameter(null, "T",
            new ArrayList<>(), new ArrayList<>())));

        ScriptClass copy = original.withTypeBindings(new LinkedHashMap<>());
        copy.addMethod(newMethod(copy, "extra"));
        assertTrue(original.getMethods("extra").isEmpty(),
            "adding a method to the copy must not modify the original");
        assertEquals(1, copy.getMethods("extra").size());
        assertThrows(UnsupportedOperationException.class,
            () -> copy.getPermittedSubtypes().add(new Type(null, "X", new ArrayList<>(), 0, new ArrayList<>())),
            "collections exposed by the model must be read-only");
        copy.setPermittedSubtypes(new ArrayList<>());
        assertTrue(original.getPermittedSubtypes().isEmpty());
        copy.setTypeParameters(new ArrayList<>());
        assertEquals(1, original.getTypeParameters().size());
    }

    @Test
    public void testScriptMethodWithTypeBindingsIsIndependent() {
        ScriptClass owner = newClass("Owner");
        ScriptMethod method = newMethod(owner, "m");
        method.setTypeParameters(List.of(new TypeParameter(null, "T",
            new ArrayList<>(), new ArrayList<>())));

        ScriptMethod copy = method.withTypeBindings(new LinkedHashMap<>());
        copy.setTypeParameters(new ArrayList<>());
        assertEquals(1, method.getTypeParameters().size(),
            "type parameter list must not be shared between copy and original");
        assertThrows(UnsupportedOperationException.class,
            () -> copy.getTypeParameters().clear(),
            "exposed collections must be read-only");
    }

    // ---------- S5: stack trace order matches the JVM (innermost first) ----------

    @Test
    public void testInterpreterStackTraceIsInnermostFirst() {
        var session = new cn.langlang.javanter.api.JavaSession();
        session.load("""
                class A { static void outer() { B.middle(); } }
                class B { static void middle() { C.inner(); } }
                class C { static void inner() { throw new IllegalStateException("boom"); } }
                """);
        var exception = assertThrows(InterpreterException.class, () -> session.callStatic("A", "outer"));
        List<InterpreterStackTraceElement> stack = exception.getInterpreterStackTrace();
        assertEquals(3, stack.size());
        assertEquals("inner", stack.get(0).getMethodName());
        assertEquals("middle", stack.get(1).getMethodName());
        assertEquals("outer", stack.get(2).getMethodName());
    }

    // ---------- M16/M17: stack element value object ----------

    @Test
    public void testInterpreterStackTraceElementContract() {
        InterpreterStackTraceElement element =
            new InterpreterStackTraceElement("A", "m", "A.java", 7);
        assertEquals(element, new InterpreterStackTraceElement("A", "m", "A.java", 7));
        assertEquals(element.hashCode(),
            new InterpreterStackTraceElement("A", "m", "A.java", 7).hashCode());
        StackTraceElement javaElement = element.toJavaStackTraceElement();
        assertEquals("A", javaElement.getClassName());
        assertEquals("m", javaElement.getMethodName());
        assertEquals("A.java", javaElement.getFileName());
        assertEquals(7, javaElement.getLineNumber());
    }

    // ---------- M1: all declared exception constants are registered ----------

    @Test
    public void testExceptionConstantsRegistered() {
        assertSame(IOException.class, ExceptionConstants.getExceptionClass("IOException"));
        assertSame(java.io.FileNotFoundException.class,
            ExceptionConstants.getExceptionClass("FileNotFoundException"));
        assertSame(IllegalAccessException.class,
            ExceptionConstants.getExceptionClass("IllegalAccessException"));
        assertSame(java.lang.reflect.InvocationTargetException.class,
            ExceptionConstants.getExceptionClass("InvocationTargetException"));
        assertSame(InterruptedException.class,
            ExceptionConstants.getExceptionClass("InterruptedException"));
    }

    // ---------- M2/M3: reflection overload resolution and conversions ----------

    public static class ReflectionTarget {
        private String secret(int value) {
            return "secret-" + value;
        }

        public String pick(int value) {
            return "int";
        }

        public String pick(String value) {
            return "string";
        }
    }

    @Test
    public void testReflectionFindsDeclaredNonPublicMethods() {
        ReflectionTarget target = new ReflectionTarget();
        java.lang.reflect.Method method =
            ReflectionMatcher.findBestMatch(ReflectionTarget.class, "secret", List.of(5), true);
        assertNotNull(method, "declared (private) method must be found when requested");
        assertEquals("secret-5", ReflectionInvoker.invokeMethod(target, method, List.of(5)));
    }

    @Test
    public void testReflectionOverloadResolutionUsesArgumentTypes() {
        ReflectionTarget target = new ReflectionTarget();
        java.lang.reflect.Method method =
            ReflectionMatcher.findBestMatch(ReflectionTarget.class, "pick", List.of("x"));
        assertNotNull(method);
        assertEquals("string", ReflectionInvoker.invokeMethod(target, method, List.of("x")));
    }

    @Test
    public void testReflectionConvertsArguments() {
        ReflectionTarget target = new ReflectionTarget();
        java.lang.reflect.Method method =
            ReflectionMatcher.findBestMatch(ReflectionTarget.class, "pick", List.of(1L));
        assertNotNull(method);
        assertEquals("int", ReflectionInvoker.invokeMethod(target, method, List.of(1L)));
    }

    public static class VarArgsTarget {
        public String join(String... parts) {
            return String.join("-", parts);
        }
    }

    @Test
    public void testReflectionVarArgsArrayNotWrappedTwice() {
        VarArgsTarget target = new VarArgsTarget();
        List<Object> args = new ArrayList<>();
        args.add(new String[]{"a", "b"});
        java.lang.reflect.Method method =
            ReflectionMatcher.findBestMatch(VarArgsTarget.class, "join", args);
        assertNotNull(method);
        assertEquals("a-b", ReflectionInvoker.invokeMethod(target, method, args));
    }

    public static class ThrowingTarget {
        public void fail() throws IOException {
            throw new IOException("checked");
        }
    }

    @Test
    public void testReflectionPreservesCheckedExceptionCause() {
        ThrowingTarget target = new ThrowingTarget();
        java.lang.reflect.Method method =
            ReflectionMatcher.findBestMatch(ThrowingTarget.class, "fail", List.of());
        assertNotNull(method);
        RuntimeException thrown = assertThrows(RuntimeException.class,
            () -> ReflectionInvoker.invokeMethod(target, method, List.of()));
        assertTrue(thrown instanceof InterpreterException);
        assertInstanceOf(IOException.class, thrown.getCause());
    }

    // ---------- M19/M20/M21: MethodBuilder ----------

    @Test
    public void testMethodBuilderBuildIsIdempotent() {
        ScriptClass owner = newClass("Owner");
        MethodBuilder builder = MethodBuilder.create(owner).name("m").returnType("int");
        ScriptMethod first = builder.build();
        ScriptMethod second = builder.build();
        assertSame(first, second, "build() must be idempotent");
    }

    @Test
    public void testMethodBuilderVarArgsRequiresParameter() {
        ScriptClass owner = newClass("Owner");
        MethodBuilder builder = MethodBuilder.create(owner).name("m").varArgs(true);
        assertThrows(IllegalStateException.class, builder::build);
    }

    @Test
    public void testMethodBuilderParsesArrayTypes() {
        ScriptClass owner = newClass("Owner");
        ScriptMethod method = MethodBuilder.create(owner)
            .name("m").param("int[]", "values").build();
        assertEquals(1, method.getParameters().size());
        assertEquals("int", method.getParameters().get(0).getType().getName());
        assertEquals(1, method.getParameters().get(0).getType().getArrayDimensions());
    }

    // ---------- TypeConverter: shared array conversion (M26) ----------

    @Test
    public void testTypeConverterConvertsPrimitiveArrays() {
        Object converted = TypeConverter.convertToArray(new Object[]{1, 2, 3}, int[].class);
        assertArrayEquals(new int[]{1, 2, 3}, (int[]) converted);
    }

    @Test
    public void testTypeConverterConvertsNestedArrays() {
        Object converted = TypeConverter.convertToArray(
            new Object[]{new Object[]{1, 2}, new Object[]{3, 4}}, int[][].class);
        assertArrayEquals(new int[][]{{1, 2}, {3, 4}}, (int[][]) converted);
    }

    @Test
    void addingBindingsPreservesTheFirstSlotAndDeclarationOrder() {
        Environment scope = new Environment().push();
        scope.defineVariable("x", null);
        assertTrue(scope.hasVariable("x"));
        scope.defineVariable("x", 2, "long");
        var first = scope.resolve("x");
        scope.defineReader("y", () -> first.get());
        scope.defineVariable("z", 5);
        assertSame(first, scope.resolve("x"));
        first.set(7);
        assertEquals(7L, scope.getVariable("y"));
        assertEquals(List.of("x", "y", "z"), new ArrayList<>(scope.getLocalVariables().keySet()));
        assertThrows(IllegalArgumentException.class, () -> scope.defineVariable("y", 0));
    }

    // ---------- M15: this-object binding can be reset ----------

    @Test
    public void testEnvironmentCanResetThisObject() {
        Environment global = new Environment();
        RuntimeObject parentThis = new RuntimeObject(newClass("Parent"));
        global.setThisObject(parentThis);

        Environment child = global.push();
        assertEquals(parentThis, child.getThisObject());
        RuntimeObject ownThis = new RuntimeObject(newClass("Child"));
        child.setThisObject(ownThis);
        assertEquals(ownThis, child.getThisObject());
        child.clearThisObject();
        assertEquals(parentThis, child.getThisObject(),
            "after clearing the local binding, this should be inherited again");
    }

    // ---------- S13: RuntimeObject API handles a null argument list ----------

    @Test
    public void testRuntimeObjectInvokeMethodNullArgsNoNpe() {
        Interpreter interpreter = new Interpreter();
        Environment env = interpreter.getGlobalEnv();
        ScriptClass service = env.registerClass("Service");
        ScriptClassBuilder.registerMethod(service, "ping", (target, args) -> "pong");
        RuntimeObject instance = new RuntimeObject(service);
        assertEquals("pong", instance.invokeMethod("ping", (List<Object>) null));
    }

    // ---------- M12: method handler lookup is deterministic ----------

    @Test
    public void testMethodHandlerResolutionIsDeterministic() {
        cn.langlang.javanter.runtime.nativesupport.StandardLibrary standardLibrary =
            new cn.langlang.javanter.runtime.nativesupport.StandardLibrary(new Interpreter());
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        list.add("a");
        // ArrayList inherits List#size; lookup must consistently hit the List handler.
        for (int i = 0; i < 20; i++) {
            assertEquals(1, standardLibrary.invokeMethod(list, "size", new ArrayList<>()));
        }
    }

    // ---------- Method dispatch on a reflection Field (M10) ----------

    public static class FieldHolder {
        public String text = "hello";
    }

    @Test
    public void testFieldGetDispatchUsesMemberName() throws Exception {
        java.lang.reflect.Field field = FieldHolder.class.getField("text");
        cn.langlang.javanter.runtime.nativesupport.StandardLibrary standardLibrary =
            new cn.langlang.javanter.runtime.nativesupport.StandardLibrary(new Interpreter());
        // A String target/argument must not be mistaken for a reflected method name.
        assertEquals("hello",
            standardLibrary.invokeMethod(field, "get", List.of(new FieldHolder())));
    }

    // ---------- Environment registers qualified names too (L8) ----------

    @Test
    public void testEnvironmentRegistersQualifiedClassName() {
        Environment env = new Environment();
        ScriptClass registered = env.registerClass("A", "p.A", 0, null, new ArrayList<>());
        assertSame(registered, env.getClass("A"));
        assertSame(registered, env.getClass("p.A"));
    }

    // ---------- getMethods/fields with duplicates (M23 helper) ----------

    @Test
    public void testScriptClassSignaturesMatch() {
        ScriptClass owner = newClass("Owner");
        ScriptMethod first = newMethod(owner, "m", "int");
        ScriptMethod sameSignature = newMethod(owner, "m", "int");
        ScriptMethod differentType = newMethod(owner, "m", "long");
        assertTrue(ScriptClass.signaturesMatch(first, sameSignature));
        assertFalse(ScriptClass.signaturesMatch(first, differentType));
    }

    // Keep Map import used (asserting class-level default package behaviour helper).
    @Test
    public void testDefaultPackageClassesSharePackage() {
        ScriptClass first = newClass("A");
        ScriptClass second = newClass("B");
        Interpreter interpreter = new Interpreter();
        Environment env = interpreter.getGlobalEnv();
        ScriptField field = new ScriptField("x", 0,
            new Type(null, "int", new ArrayList<>(), 0, new ArrayList<>()), null, first);
        first.addField(field);
        Map<String, Object> ignored = new LinkedHashMap<>();
        assertNotNull(ignored);
        env.setCurrentClass(second);
        assertDoesNotThrow(() -> AccessController.checkFieldAccess(field, first, env));
    }
}
