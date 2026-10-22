package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaInterpreter;
import org.junit.jupiter.api.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reflection completion (category 1 + 2): declared vs inherited members, annotations,
 * parameters/generic metadata, record/enum/sealed metadata, varargs invocation and
 * explicit unsupported-API errors.
 */
public class ReflectionCompletionTest {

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
        interpreter.execute("public class Test { public static void main(String[] args) {"
                + body + "} }");
        return outputStream.toString().trim();
    }

    private String runWithHelpers(String body, String helpers) {
        interpreter.execute("public class Test { public static void main(String[] args) {"
                + body + "} }" + helpers);
        return outputStream.toString().trim();
    }

    // ---------------- category 1: declared vs inherited ----------------

    @Test
    public void testDeclaredVersusInheritedMembers() {
        assertEquals("2\n1\n1\n2", runWithHelpers(
            "System.out.println(Child.class.getFields().length);"      // inherited + own
            + "System.out.println(Child.class.getDeclaredFields().length);"
            + "System.out.println(Child.class.getDeclaredMethods().length);"
            + "System.out.println(Child.class.getMethods().length);",  // inherited methods visible
            "class Base { public int baseField; public void baseMethod() { } }"
            + " class Child extends Base { public int childField; public void childMethod() { } }"));
    }

    @Test
    public void testGetMethodVersusGetDeclaredMethod() {
        String helpers = "class Base { public void inherited(int x) { } }"
            + " class Child extends Base { public void own(String s) { } }";
        assertEquals("inherited\nerror", runWithHelpers(
            "System.out.println(Child.class.getMethod(\"inherited\", int.class).getName());"
            + "try { System.out.println(Child.class.getDeclaredMethod(\"inherited\", int.class)"
            + " .getName()); } catch (Exception e) { System.out.println(\"error\"); }", helpers));
    }

    @Test
    public void testFieldDeclaredVersusInheritedLookup() {
        String helpers = "class Base { public int baseField; } class Child extends Base { public int childField; }";
        assertEquals("error\nbaseField", runWithHelpers(
            "try { System.out.println(Child.class.getDeclaredField(\"baseField\").getName()); }"
            + " catch (Exception e) { System.out.println(\"error\"); }"
            + "System.out.println(Child.class.getField(\"baseField\").getName());", helpers));
    }

    @Test
    public void testMethodInvokeWithVarArgs() {
        assertEquals("15", runWithHelpers(
            "java.lang.reflect.Method m = Sum.class.getMethod(\"sum\", int[].class);"
            + "System.out.println(m.invoke(null, new int[]{1, 2, 3, 4, 5}));",
            "class Sum { public static int sum(int... xs) {"
            + " int t = 0; for (int x : xs) t += x; return t; } }"));
    }

    @Test
    public void testFieldSetConvertsNumericTypes() {
        assertEquals("42\n7", runWithHelpers(
            "Holder h = new Holder();"
            + "java.lang.reflect.Field f = Holder.class.getField(\"value\");"
            + "f.setInt(h, 42);"
            + "System.out.println(h.value);"
            + "f.set(h, 7L);"
            + "System.out.println(f.getInt(h));", "class Holder { public int value; }"));
    }

    // ---------------- category 1: annotations ----------------

    @Test
    public void testClassMethodFieldAnnotations() {
        String helpers = "@Deprecated class Annotated {"
            + " @Deprecated public int field;"
            + " @Deprecated public void method(@Deprecated String param) { } }";
        assertEquals("true\n1\ntrue\nDeprecated\n1", runWithHelpers(
            "System.out.println(Annotated.class.isAnnotationPresent(Deprecated.class));"
            + "System.out.println(Annotated.class.getAnnotations().length);"
            + "java.lang.reflect.Field f = Annotated.class.getField(\"field\");"
            + "System.out.println(f.isAnnotationPresent(Deprecated.class));"
            + "java.lang.reflect.Method m = Annotated.class.getMethod(\"method\", String.class);"
            + "System.out.println(m.getAnnotation(Deprecated.class).annotationType().getSimpleName());"
            + "System.out.println(m.getParameters()[0].getAnnotations().length);", helpers));
    }

    @Test
    public void testAnnotationElementValuesViaProxy() {
        String helpers = "class Annotated {"
            + " @SuppressWarnings({\"unchecked\", \"rawtypes\"}) public void m() { } }";
        assertEquals("2\nunchecked", runWithHelpers(
            "java.lang.reflect.Method m = Annotated.class.getMethod(\"m\");"
            + "SuppressWarnings w = (SuppressWarnings) m.getAnnotation(SuppressWarnings.class);"
            + "System.out.println(w.value().length);"
            + "System.out.println(w.value()[0]);", helpers));
    }

    @Test
    public void testClassAnnotationWithElements() {
        String helpers = "@SuppressWarnings(\"all\") class Annotated { }";
        assertEquals("all", runWithHelpers(
            "SuppressWarnings w = (SuppressWarnings) Annotated.class"
            + " .getAnnotation(SuppressWarnings.class);"
            + "System.out.println(w.value()[0]);", helpers));
    }

    // ---------------- category 1: class metadata ----------------

    @Test
    public void testRecordClassMetadata() {
        assertEquals("true\n2\nv\nint\nfalse", runWithHelpers(
            "System.out.println(Point.class.isRecord());"
            + "System.out.println(Point.class.getRecordComponents().length);"
            + "Object c = Point.class.getRecordComponents()[0];"
            + "System.out.println(c.getName());"
            + "System.out.println(c.getType().getName());"
            + "System.out.println(c.getAccessor().isStatic());",
            "record Point(int v, String name) { }"));
    }

    @Test
    public void testEnumAndSealedClassMetadata() {
        assertEquals("true\n2\n0", runWithHelpers(
            "System.out.println(Shape.class.isEnum());"
            + "System.out.println(Shape.A.getDeclaringClass().getEnumConstants().length);"
            + "System.out.println(Sealed.class.getPermittedSubclasses().length);",
            "enum Shape { A, B } class Sealed { }"));
    }

    @Test
    public void testSealedHierarchyMetadata() {
        assertEquals("true\n1", runWithHelpers(
            "System.out.println(Sealed.class.isSealed());"
            + "System.out.println(Sealed.class.getPermittedSubclasses().length);",
            "sealed class Sealed permits Sub { } final class Sub extends Sealed { }"));
    }

    @Test
    public void testNestMembersAndDeclaredClasses() {
        assertEquals("1\n2", runWithHelpers(
            "System.out.println(Outer.class.getDeclaredClasses().length);"
            + "System.out.println(Outer.class.getNestMembers().length);",
            "class Outer { static class Inner { } }"));
    }

    @Test
    public void testUnsupportedClassApisFailExplicitly() {
        assertEquals("unsupported", runWithHelpers(
            "try { Foo.class.getModule(); System.out.println(\"supported\"); }"
            + " catch (RuntimeException e) { System.out.println(\"unsupported\"); }",
            "class Foo { }"));
    }

    // ---------------- category 2: parameters & generic metadata ----------------

    @Test
    public void testMethodParameterMetadata() {
        assertEquals("first\nint\nfalse\nlast\n[Ljava.lang.String;\ntrue\n2", runWithHelpers(
            "java.lang.reflect.Method m = Sample.class.getMethod(\"method\", int.class, String[].class);"
            + "System.out.println(m.getParameters()[0].getName());"
            + "System.out.println(m.getParameters()[0].getType().getName());"
            + "System.out.println(m.getParameters()[0].isVarArgs());"
            + "System.out.println(m.getParameters()[1].getName());"
            + "System.out.println(m.getParameters()[1].getType().getName());"
            + "System.out.println(m.getParameters()[1].isVarArgs());"
            + "System.out.println(m.getParameterCount());",
            "class Sample { public void method(int first, String... last) { } }"));
    }

    @Test
    public void testMethodExceptionTypes() {
        assertEquals("2\njava.io.IOException", runWithHelpers(
            "java.lang.reflect.Method m = Sample.class.getMethod(\"run\");"
            + "System.out.println(m.getExceptionTypes().length);"
            + "System.out.println(m.getExceptionTypes()[1].getName());",
            "class Sample { public void run() throws RuntimeException, java.io.IOException { } }"));
    }

    @Test
    public void testGenericReturnAndParameterTypes() {
        assertEquals("java.util.List<java.lang.String>\nT\nT", runWithHelpers(
            "System.out.println(Generic.class.getMethod(\"list\").getGenericReturnType()"
            + " .getTypeName());"
            + "java.lang.reflect.Method id = Generic.class.getMethod(\"id\", Object.class);"
            + "System.out.println(id.getGenericReturnType().getTypeName());"
            + "System.out.println(id.getTypeParameters()[0].getName());",
            "class Generic {"
            + " public java.util.List<String> list() { return null; }"
            + " public <T> T id(T value) { return value; } }"));
    }

    @Test
    public void testGenericClassTypeParameters() {
        assertEquals("T\njava.lang.Number", runWithHelpers(
            "System.out.println(Box.class.getTypeParameters()[0].getName());"
            + "System.out.println(Box.class.getTypeParameters()[0].getBounds()[0]"
            + " .getTypeName());",
            "class Box<T extends Number> { }"));
    }

    @Test
    public void testConstructorMetadata() {
        assertEquals("name\nint\n0\ntrue", runWithHelpers(
            "java.lang.reflect.Constructor c = Sample.class.getConstructor(String.class, int.class);"
            + "System.out.println(c.getParameters()[0].getName());"
            + "System.out.println(c.getParameters()[1].getType().getName());"
            + "System.out.println(c.getExceptionTypes().length);"
            + "System.out.println(c.getParameters().length == 2);",
            "class Sample { public Sample(String name, int age) { } }"));
    }

    @Test
    public void testConstructorNewInstancePropagatesFailure() {
        assertEquals("error", runWithHelpers(
            "java.lang.reflect.Constructor c = Sample.class.getConstructor(int.class);"
            + "try { c.newInstance(-1); System.out.println(\"created\"); }"
            + "catch (RuntimeException e) { System.out.println(\"error\"); }",
            "class Sample { public Sample(int value) {"
            + " if (value < 0) throw new IllegalArgumentException(\"negative\"); } }"));
    }

    @Test
    public void testHostReflectionMetadataIsReachable() {
        assertEquals("true\n0\n0", run(
            "java.lang.reflect.Method m = String.class.getMethod(\"substring\", int.class);"
            + "System.out.println(m.getParameters().length == 1);"
            + "System.out.println(m.getExceptionTypes().length);"
            + "System.out.println(String.class.getTypeParameters().length);"));
    }

    @Test
    public void testAnnotatedFieldAndMethodGenericMetadata() {
        assertEquals("java.util.List<java.lang.String>\nvoid", runWithHelpers(
            "java.lang.reflect.Field f = Sample.class.getField(\"text\");"
            + "System.out.println(f.getGenericType().getTypeName());"
            + "java.lang.reflect.Method m = Sample.class.getMethod(\"run\");"
            + "System.out.println(m.getReturnType().getSimpleName());",
            "class Sample { public java.util.List<String> text;"
            + " public void run() { } }"));
    }
}
