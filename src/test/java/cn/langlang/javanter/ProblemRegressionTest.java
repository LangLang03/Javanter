package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaInterpreter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptClassBuilder;
import org.junit.jupiter.api.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for the defects reported in {@code 问题.md} that are
 * observable from script code.
 */
public class ProblemRegressionTest {

    private JavaInterpreter interpreter;
    private ByteArrayOutputStream outputStream;
    private PrintStream originalOut;

    @BeforeEach
    public void setUp() {
        interpreter = new JavaInterpreter();
        interpreter.enableLombokStyleAnnotations();
        outputStream = new ByteArrayOutputStream();
        originalOut = System.out;
        System.setOut(new PrintStream(outputStream));
    }

    @AfterEach
    public void tearDown() {
        System.setOut(originalOut);
    }

    private String getOutput() {
        return outputStream.toString().trim();
    }

    // ---------- S1: AllArgsConstructor index alignment with static fields ----------

    @Test
    public void testAllArgsConstructorSkipsStaticFields() {
        String source = "import Data; import AllArgsConstructor;"
            + "public class Test { public static void main(String[] args) {"
            + "  P p = new P(\"John\", 30);"
            + "  System.out.println(p.getName());"
            + "  System.out.println(p.getAge());"
            + "} }"
            + "@Data @AllArgsConstructor class P { static int counter = 99; private String name; private int age; }";
        interpreter.execute(source);
        assertEquals("John\n30", getOutput());
    }

    // ---------- S3: overloaded constructor selection ----------

    @Test
    public void testOverloadedConstructorSelection() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  Foo f = new Foo(\"x\");"
            + "  System.out.println(f.getKind());"
            + "} }"
            + "class Foo { private String kind;"
            + "  public Foo(int value) { kind = \"int\"; }"
            + "  public Foo(String value) { kind = \"string\"; }"
            + "  public String getKind() { return kind; } }";
        interpreter.execute(source);
        assertEquals("string", getOutput());
    }

    // ---------- S7: unmatched catch must not skip finally/resources ----------

    @Test
    public void testFinallyRunsWhenCatchDoesNotMatch() {
        String source = "import java.io.IOException; import java.io.StringWriter;"
            + "public class Test { public static void main(String[] args) {"
            + "  try (StringWriter writer = new StringWriter()) {"
            + "    throw new RuntimeException(\"boom\");"
            + "  } catch (IOException e) {"
            + "    System.out.println(\"wrong catch\");"
            + "  } finally {"
            + "    System.out.println(\"finally ran\");"
            + "  }"
            + "} }";
        assertThrows(RuntimeException.class, () -> interpreter.execute(source));
        assertTrue(getOutput().contains("finally ran"),
            "finally block must run even when no catch matches, output: " + getOutput());
        assertFalse(getOutput().contains("wrong catch"));
    }

    // ---------- S8: finally throwing a causeless exception must not NPE ----------

    @Test
    public void testFinallyExceptionWithoutCauseDoesNotNpe() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  try { throw new RuntimeException(\"primary\"); }"
            + "  finally { throw new RuntimeException(\"from finally\"); }"
            + "} }";
        RuntimeException thrown = assertThrows(RuntimeException.class,
            () -> interpreter.execute(source));
        assertTrue(String.valueOf(thrown.getMessage()).contains("from finally"),
            "finally exception should propagate, got: " + thrown.getMessage());
    }

    // ---------- S9: implicit super() constructor ----------

    @Test
    public void testImplicitSuperConstructorRuns() {
        String source = "public class Test { public static void main(String[] args) { new Child(); } }"
            + "class Parent { public Parent() { System.out.println(\"parent ctor\"); } }"
            + "class Child extends Parent { public Child() { System.out.println(\"child ctor\"); } }";
        interpreter.execute(source);
        assertEquals("parent ctor\nchild ctor", getOutput());
    }

    // ---------- S10: cast to an unresolvable type must fail ----------

    @Test
    public void testCastToUnknownTypeRejected() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  Object o = new A();"
            + "  try { Object x = (Unknown) o; System.out.println(\"no error\"); }"
            + "  catch (RuntimeException e) { System.out.println(\"rejected\"); }"
            + "} } class A { }";
        interpreter.execute(source);
        assertEquals("rejected", getOutput());
    }

    // ---------- S14: overload with different parameter types is not hidden ----------

    @Test
    public void testSuperOverloadNotHiddenByDifferentParameterType() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  Child c = new Child();"
            + "  c.foo(\"x\");"
            + "} }"
            + "class Parent { public void foo(String s) { System.out.println(\"parent-string\"); } }"
            + "class Child extends Parent { public void foo(int i) { System.out.println(\"child-int\"); } }";
        interpreter.execute(source);
        assertEquals("parent-string", getOutput());
    }

    // ---------- S15: varargs with zero arguments ----------

    @Test
    public void testVarArgsWithZeroArguments() {
        String source = "public class Test {"
            + "  public static int sum(int... nums) { int total = 0; for (int n : nums) total += n; return total; }"
            + "  public static void main(String[] args) { System.out.println(sum()); }"
            + "}";
        interpreter.execute(source);
        assertEquals("0", getOutput());
    }

    // ---------- S16/S17: varargs arity/type violations are rejected ----------

    @Test
    public void testVarArgsTooFewFixedArgumentsRejected() {
        String source = "public class Test {"
            + "  public static void foo(String required, int... nums) { }"
            + "  public static void main(String[] args) {"
            + "    try { foo(); System.out.println(\"accepted\"); }"
            + "    catch (RuntimeException e) { System.out.println(\"rejected\"); }"
            + "  }"
            + "}";
        interpreter.execute(source);
        assertEquals("rejected", getOutput());
    }

    @Test
    public void testVarArgsElementTypeMismatchRejected() {
        String source = "public class Test {"
            + "  public static int sum(int... nums) { return 0; }"
            + "  public static void main(String[] args) {"
            + "    try { sum(\"x\"); System.out.println(\"accepted\"); }"
            + "    catch (RuntimeException e) { System.out.println(\"rejected\"); }"
            + "  }"
            + "}";
        interpreter.execute(source);
        assertEquals("rejected", getOutput());
    }

    // ---------- S21: catch type matching must not use substring matching ----------

    @Test
    public void testCatchDoesNotMatchBySubstring() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  try { throw new NullPointerException(\"npe\"); }"
            + "  catch (Point e) { System.out.println(\"wrong\"); }"
            + "  catch (RuntimeException e) { System.out.println(\"right\"); }"
            + "} } class Point { }";
        interpreter.execute(source);
        assertEquals("right", getOutput());
    }

    // ---------- S7 (part 2): resources are closed before finally ----------

    @Test
    public void testResourceClosedWhenCatchDoesNotMatch() {
        String source = "import java.io.IOException;"
            + "public class Test { public static void main(String[] args) {"
            + "  try (Res resource = new Res()) {"
            + "    throw new RuntimeException(\"boom\");"
            + "  } catch (IOException e) {"
            + "    System.out.println(\"wrong catch\");"
            + "  } finally {"
            + "    System.out.println(\"finally ran\");"
            + "  }"
            + "} } class Res { public void close() { System.out.println(\"resource closed\"); } }";
        assertThrows(RuntimeException.class, () -> interpreter.execute(source));
        assertEquals("resource closed\nfinally ran", getOutput());
    }

    @Test
    public void testReturnFromCatchStillRunsFinally() {
        String source = "public class Test {"
            + "  public static int run() {"
            + "    try { throw new RuntimeException(\"boom\"); }"
            + "    catch (RuntimeException e) { return 1; }"
            + "    finally { System.out.println(\"finally\"); }"
            + "  }"
            + "  public static void main(String[] args) { System.out.println(run()); }"
            + "}";
        interpreter.execute(source);
        assertEquals("finally\n1", getOutput());
    }

    // ---------- S11: package-private visibility honours declared packages ----------

    @Test
    public void testPackagePrivateAcrossPackagesIsRejected() {
        interpreter.load("package p1; class PackageHidden { int secret = 7; public PackageHidden() { } }");
        String source = "package p2; public class Test { public static void main(String[] args) {"
            + "  p1.PackageHidden hidden = new p1.PackageHidden();"
            + "  System.out.println(hidden.secret);"
            + "} }";
        assertThrows(RuntimeException.class, () -> interpreter.execute(source));
    }

    @Test
    public void testSamePackagePrivateAccessIsAllowed() {
        interpreter.load("package p1; class PackageVisible { int value = 7; public PackageVisible() { } }");
        String source = "package p1; public class Test { public static void main(String[] args) {"
            + "  PackageVisible visible = new PackageVisible();"
            + "  System.out.println(visible.value);"
            + "} }";
        interpreter.execute(source);
        assertEquals("7", getOutput());
    }

    // ---------- record equals/hashCode/toString are value based ----------

    @Test
    public void testRecordValueSemantics() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  Point a = new Point(1, 2);"
            + "  Point b = new Point(1, 2);"
            + "  Point c = new Point(1, 3);"
            + "  System.out.println(a.equals(b));"
            + "  System.out.println(a.equals(c));"
            + "  System.out.println(a.hashCode() == b.hashCode());"
            + "  System.out.println(a);"
            + "} } record Point(int x, int y) { }";
        interpreter.execute(source);
        assertEquals("true\nfalse\ntrue\nPoint[x=1, y=2]", getOutput());
    }

    // ---------- S22: missing field is an error, not null ----------

    @Test
    public void testMissingFieldThrows() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  A a = new A();"
            + "  System.out.println(a.doesNotExist);"
            + "} } class A { }";
        RuntimeException thrown = assertThrows(RuntimeException.class,
            () -> interpreter.execute(source));
        assertTrue(String.valueOf(thrown.getMessage()).contains("doesNotExist"),
            "error should mention the field, got: " + thrown.getMessage());
    }

    // ---------- S23: value class cast of an inherited interface default method ----------

    @Test
    public void testAnonymousClassInheritedDefaultMethod() {
        String source = "interface Greeter { default void hello() { System.out.println(\"default hello\"); } void run(); }"
            + "public class Test { public static void main(String[] args) {"
            + "  Greeter g = new Greeter() { public void run() { System.out.println(\"run\"); } };"
            + "  g.run();"
            + "  g.hello();"
            + "} }";
        interpreter.execute(source);
        assertEquals("run\ndefault hello", getOutput());
    }

    // ---------- M1/M5: checked host exception can be caught by type ----------

    @Test
    public void testCheckedHostExceptionCanBeCaught() {
        String source = "import java.io.FileInputStream; import java.io.IOException;"
            + "public class Test { public static void main(String[] args) {"
            + "  try { FileInputStream input = new FileInputStream(\"/definitely/not/here-xyz\"); }"
            + "  catch (IOException e) { System.out.println(\"caught io\"); }"
            + "} }";
        interpreter.execute(source);
        assertEquals("caught io", getOutput());
    }

    // ---------- M3: reflection bridge converts Long to int ----------

    @Test
    public void testReflectionConvertsLongToInt() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  StringBuilder sb = new StringBuilder(\"hello\");"
            + "  System.out.println(sb.charAt(1L));"
            + "} }";
        interpreter.execute(source);
        assertEquals("e", getOutput());
    }

    // ---------- M4: explicit array for varargs is not wrapped again ----------

    @Test
    public void testVarArgsArrayPassedThrough() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  String[] parts = new String[]{\"a\", \"b\"};"
            + "  System.out.println(String.join(\"-\", parts));"
            + "} }";
        interpreter.execute(source);
        assertEquals("a-b", getOutput());
    }

    // ---------- M26: array field initializer keeps its declared array type ----------

    @Test
    public void testArrayFieldInitializerIsTyped() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  A a = new A();"
            + "  System.out.println(a.nums.length);"
            + "  System.out.println(a.nums[1]);"
            + "} } class A { int[] nums = new int[]{1, 2, 3}; }";
        interpreter.execute(source);
        assertEquals("3\n2", getOutput());
    }

    // ---------- M11: float[]/short[] .length ----------

    @Test
    public void testPrimitiveArrayLength() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  float[] f = new float[3];"
            + "  short[] s = new short[2];"
            + "  System.out.println(f.length);"
            + "  System.out.println(s.length);"
            + "} }";
        interpreter.execute(source);
        assertEquals("3\n2", getOutput());
    }

    // ---------- M13: unknown class instantiation reports an error ----------

    @Test
    public void testUnknownClassInstantiationThrows() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  Object o = new classDoesNotExistXyz();"
            + "} }";
        RuntimeException thrown = assertThrows(RuntimeException.class,
            () -> interpreter.execute(source));
        assertNotNull(thrown);
    }

    // ---------- M22/M23: @Data deep equals + no duplicate members ----------

    @Test
    public void testDataDeepEqualsForArraysAndNestedObjects() {
        String source = "import Data; import AllArgsConstructor;"
            + "public class Test { public static void main(String[] args) {"
            + "  int[] values = new int[]{1, 2};"
            + "  Holder a = new Holder(values, new Inner(5));"
            + "  Holder b = new Holder(new int[]{1, 2}, new Inner(5));"
            + "  System.out.println(a.equals(b));"
            + "  System.out.println(a.hashCode() == b.hashCode());"
            + "} }"
            + "@Data @AllArgsConstructor class Inner { private int v; }"
            + "@Data @AllArgsConstructor class Holder { private int[] nums; private Inner inner; }";
        interpreter.execute(source);
        assertEquals("true\ntrue", getOutput());
    }

    @Test
    public void testDataAndGetterDoNotRegisterDuplicateMethod() {
        String source = "import Data; import Getter;"
            + "public class Test { public static void main(String[] args) {"
            + "  P p = new P(); p.setName(\"x\"); System.out.println(p.getName());"
            + "} }"
            + "@Data @Getter class P { private String name; }";
        interpreter.execute(source);
        assertEquals("x", getOutput());
        ScriptClass scriptClass = interpreter.getClass("P");
        assertNotNull(scriptClass);
        assertEquals(1, scriptClass.getMethods("getName").size(),
            "getter must be registered exactly once");
    }

    // ---------- M25: iterating a Map must not silently do nothing ----------

    @Test
    public void testForEachOverMapThrows() {
        String source = "import java.util.HashMap; import java.util.Map;"
            + "public class Test { public static void main(String[] args) {"
            + "  Map<String, Integer> map = new HashMap<>();"
            + "  map.put(\"a\", 1);"
            + "  for (String key : map) { System.out.println(key); }"
            + "} }";
        assertThrows(RuntimeException.class, () -> interpreter.execute(source));
    }

    // ---------- M27: synchronized(null) throws instead of using a fresh lock ----------

    @Test
    public void testSynchronizedNullThrows() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  Object lock = null;"
            + "  synchronized (lock) { System.out.println(\"inside\"); }"
            + "} }";
        assertThrows(RuntimeException.class, () -> interpreter.execute(source));
    }

    // ---------- M30: unbound identifier used as class receiver ----------

    @Test
    public void testClassLiteralMethodReceiverFallback() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  System.out.println(String.valueOf(42));"
            + "} }";
        interpreter.execute(source);
        assertEquals("42", getOutput());
    }

    // ---------- S4/S13: runtime object API ----------

    @Test
    public void testApiNewInstanceRunsConstructorAndFields() {
        interpreter.load("class Person { private String name;"
            + "  public Person(String n) { this.name = n; }"
            + "  public String getName() { return name; } }");
        Object person = interpreter.newInstance("Person", "John");
        assertNotNull(person);
        assertEquals("John", interpreter.invokeMethod(person, "getName"));
    }

    @Test
    public void testRuntimeObjectInvokeMethodWithNullArgs() {
        Environment env = interpreter.getGlobalEnvironment();
        ScriptClass service = env.registerClass("Service");
        ScriptClassBuilder.registerMethod(service, "ping", (target, args) -> "pong");
        Object instance = interpreter.newInstance("Service");
        assertTrue(instance instanceof RuntimeObject);
        RuntimeObject runtimeObject = (RuntimeObject) instance;
        assertEquals("pong", runtimeObject.invokeMethod("ping", (List<Object>) null));
    }

    // ---------- S6: a script object can be handed to a host thread ----------

    @Test
    public void testHostThreadRunsScriptTask() {
        String source = "public class Test { public static void main(String[] args) {"
            + "  Thread thread = new Thread(new Task());"
            + "  thread.start();"
            + "  try { thread.join(); } catch (Exception e) { }"
            + "} } class Task { public void run() { System.out.println(\"task ran\"); } }";
        interpreter.execute(source);
        assertEquals("task ran", getOutput());
    }

    // ---------- enum name()/ordinal() ----------

    @Test
    public void testEnumNameAndOrdinal() {
        String source = "enum Color { RED, GREEN, BLUE }"
            + "public class Test { public static void main(String[] args) {"
            + "  System.out.println(Color.GREEN.name());"
            + "  System.out.println(Color.GREEN.ordinal());"
            + "} }";
        interpreter.execute(source);
        assertEquals("GREEN\n1", getOutput());
    }
}
