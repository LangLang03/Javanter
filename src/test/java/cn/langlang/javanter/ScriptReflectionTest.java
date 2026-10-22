package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaInterpreter;
import org.junit.jupiter.api.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Behaviour of Java reflection when script code reflects on script-defined classes.
 *
 * <p>Script classes are represented by {@code ScriptClass} handles instead of host
 * {@code Class} objects, so the reflection API subset has to be implemented over the
 * script model. These tests pin down the supported behaviour (class literals,
 * Class.forName, fields/methods/constructors, invocation, static members).</p>
 */
public class ScriptReflectionTest {

    private JavaInterpreter interpreter;
    private ByteArrayOutputStream outputStream;
    private PrintStream originalOut;

    @BeforeEach
    public void setUp() {
        interpreter = new JavaInterpreter();
        outputStream = new ByteArrayOutputStream();
        originalOut = System.out;
        System.setOut(new PrintStream(outputStream));
    }

    @AfterEach
    public void tearDown() {
        System.setOut(originalOut);
    }

    private String run(String body) {
        String source = "import java.lang.reflect.Field; import java.lang.reflect.Method;"
            + " import java.lang.reflect.Constructor;"
            + "public class Test { public static void main(String[] args) {"
            + "  class Foo {"
            + "    public int x = 7;"
            + "    public static int count = 0;"
            + "    private String secret = \"s\";"
            + "    public Foo() {}"
            + "    public Foo(int x) { this.x = x; }"
            + "    public int bar(int a) { return a + 1; }"
            + "    public static int twice(int a) { return a * 2; }"
            + "    public String getSecret() { return secret; }"
            + "    public void setSecret(String s) { this.secret = s; }"
            + "  }"
            + body
            + "} }";
        interpreter.execute(source);
        return outputStream.toString().trim();
    }

    @Test
    public void testClassLiteralOfScriptClass() {
        assertEquals("Foo\nFoo\nFoo", run(
            "System.out.println(Foo.class.getName());"
            + "System.out.println(Foo.class.getSimpleName());"
            + "System.out.println(Foo.class.getCanonicalName());"));
    }

    @Test
    public void testGetClassOfScriptInstance() {
        assertEquals("Foo\ntrue", run(
            "Foo f = new Foo();"
            + "System.out.println(f.getClass().getName());"
            + "System.out.println(f.getClass().equals(Foo.class));"));
    }

    @Test
    public void testDeclaredMembers() {
        assertEquals("3\n4\n2", run(
            "System.out.println(Foo.class.getDeclaredFields().length);"
            + "System.out.println(Foo.class.getDeclaredMethods().length);"
            + "System.out.println(Foo.class.getDeclaredConstructors().length);"));
    }

    @Test
    public void testFieldAndMethodLookup() {
        assertEquals("x\nbar", run(
            "System.out.println(Foo.class.getField(\"x\").getName());"
            + "System.out.println(Foo.class.getMethod(\"bar\", int.class).getName());"));
    }

    @Test
    public void testNewInstanceWithoutArguments() {
        assertEquals("7", run(
            "Foo f = (Foo) Foo.class.newInstance();"
            + "System.out.println(f.x);"));
    }

    @Test
    public void testNewInstanceThroughConstructor() {
        assertEquals("11", run(
            "Constructor c = Foo.class.getConstructor(int.class);"
            + "Foo f = (Foo) c.newInstance(11);"
            + "System.out.println(f.x);"));
    }

    @Test
    public void testInvokeInstanceAndStaticMethod() {
        assertEquals("42\n10", run(
            "Foo f = new Foo();"
            + "Method instanceMethod = Foo.class.getMethod(\"bar\", int.class);"
            + "System.out.println(instanceMethod.invoke(f, 41));"
            + "Method staticMethod = Foo.class.getMethod(\"twice\", int.class);"
            + "System.out.println(staticMethod.invoke(null, 5));"));
    }

    @Test
    public void testFieldGetAndSetForInstanceAndStaticFields() {
        assertEquals("7\n9\n5", run(
            "Foo f = new Foo();"
            + "Field x = Foo.class.getField(\"x\");"
            + "System.out.println(x.get(f));"
            + "x.set(f, 9);"
            + "System.out.println(f.x);"
            + "Field count = Foo.class.getField(\"count\");"
            + "count.set(null, 5);"
            + "System.out.println(count.get(null));"));
    }

    @Test
    public void testPrivateFieldAccessThroughReflection() {
        assertEquals("private\ntrue", run(
            "Foo f = new Foo();"
            + "Field secret = Foo.class.getDeclaredField(\"secret\");"
            + "secret.set(f, \"private\");"
            + "System.out.println(f.getSecret());"
            + "System.out.println(secret.get(f).equals(\"private\"));"));
    }

    @Test
    public void testClassForNameResolvesScriptClass() {
        assertEquals("Foo\ntrue", run(
            "Object c = Class.forName(\"Foo\");"
            + "System.out.println(((Class) c).getName());"
            + "System.out.println(c.equals(Foo.class));"));
    }

    @Test
    public void testTypeChecksOnScriptClassHandle() {
        assertEquals("true\ntrue\n0\n7", run(
            "Foo f = new Foo();"
            + "System.out.println(Foo.class.isInstance(f));"
            + "System.out.println(Foo.class.isAssignableFrom(Foo.class));"
            + "System.out.println(Foo.class.getModifiers());"
            + "Object o = new Foo();"
            + "Foo cast = (Foo) Foo.class.cast(o);"
            + "System.out.println(cast.x);"));
    }

    @Test
    public void testClassHandleIsUsableAsClassValue() {
        assertEquals("true\ntrue", run(
            "System.out.println(Foo.class instanceof Class);"
            + "System.out.println(Object.class.isAssignableFrom(Foo.class));"));
    }

    @Test
    public void testMethodMetadata() {
        assertEquals("1\nint\nFoo", run(
            "Method m = Foo.class.getMethod(\"bar\", int.class);"
            + "System.out.println(m.getParameterTypes().length);"
            + "System.out.println(m.getReturnType().getName());"
            + "System.out.println(m.getDeclaringClass().getName());"));
    }

    @Test
    public void testFieldMetadata() {
        assertEquals("x\nint\nfalse", run(
            "Field field = Foo.class.getField(\"x\");"
            + "System.out.println(field.getName());"
            + "System.out.println(field.getType().getName());"
            + "System.out.println(field.isStatic());"));
    }

    @Test
    public void testSetAccessibleIsNoOp() {
        assertEquals("ok\nok", run(
            "Method m = Foo.class.getMethod(\"bar\", int.class);"
            + "m.setAccessible(true);"
            + "System.out.println(\"ok\");"
            + "Field f = Foo.class.getField(\"x\");"
            + "f.setAccessible(true);"
            + "System.out.println(\"ok\");"));
    }

    @Test
    public void testMissingMemberReportsError() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  class Foo { public int x; }"
            + "  try { Foo.class.getMethod(\"missing\"); System.out.println(\"no error\"); }"
            + "  catch (Exception e) { System.out.println(\"error reported\"); }"
            + "} }";
        interpreter.execute(source);
        assertEquals("error reported", outputStream.toString().trim());
    }

    @Test
    public void testClassLiteralEqualityAndInstanceOf() {
        assertEquals("true\ntrue", run(
            "System.out.println(Foo.class == Foo.class);"
            + "System.out.println(Foo.class.equals(Foo.class));"));
    }
}
