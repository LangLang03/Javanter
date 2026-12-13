package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.api.Source;
import cn.langlang.javanter.analyzer.Analysis;
import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for the issues found by the independent code review:
 * pattern-switch null/default/fall-through semantics, static initialization of
 * interface/enum/record, static field key isolation, initialization failure state,
 * concurrency, shadowing, anonymous-class ordering, array/record patterns,
 * reflection fidelity and analyzer acceptance of fully-qualified names.
 */
public class ReviewFixRegressionTest {

    private JavaSession interpreter;
    private ByteArrayOutputStream output;
    private PrintStream originalOut;

    @BeforeEach
    public void setUp() {
        interpreter = new JavaSession();
        output = new ByteArrayOutputStream();
        originalOut = System.out;
        System.setOut(new PrintStream(output));
    }

    @AfterEach
    public void tearDown() {
        System.setOut(originalOut);
    }

    private void execute(String body) {
        interpreter.execute("public class Test { public static void main(String[] args) throws Exception {"
                + body + "} }");
    }

    private void executeWithTypes(String body, String types) {
        interpreter.execute("public class Test { public static void main(String[] args) throws Exception {"
                + body + "} }" + types);
    }

    private String out() {
        return output.toString().trim();
    }

    // ------------------------------------------------------------------
    // switch null/default/fall-through (B1-B4)
    // ------------------------------------------------------------------

    @Test
    public void nullSelectorWithoutNullCaseThrowsNullPointerException() {
        execute("Object o = null;"
                + "try { switch (o) { case String s -> System.out.println(\"s\");"
                + " default -> System.out.println(\"d\"); } }"
                + "catch (NullPointerException e) { System.out.println(\"npe\"); }");
        assertEquals("npe", out());
    }

    @Test
    public void nullSwitchExpressionWithoutNullCaseThrows() {
        execute("Object o = null;"
                + "try { Object r = switch (o) { case String s -> \"s\"; default -> \"d\"; }; }"
                + "catch (NullPointerException e) { System.out.println(\"npe\"); }");
        assertEquals("npe", out());
    }

    @Test
    public void nullAndDefaultCombinedLabelHandlesNull() {
        execute("Object o = null;"
                + "System.out.println(switch (o) { case null, default -> \"nd\"; });"
                + "Object v = 1;"
                + "System.out.println(switch (v) { case null, default -> \"nd\"; });");
        assertEquals("nd\nnd", out());
    }

    @Test
    public void expressionSwitchDefaultBeforeConstantLabels() {
        executeWithTypes("C c = C.G;"
                        + "System.out.println(switch (c) { default -> \"d\";"
                        + " case R -> \"r\"; case G -> \"g\"; });",
                " enum C { R, G }");
        assertEquals("g", out());
    }

    @Test
    public void expressionSwitchColonFallThroughYields() {
        executeWithTypes("C c = C.R;"
                        + "int n = switch (c) { case R: case G: yield 7; default: yield 0; };"
                        + "System.out.println(n);",
                " enum C { R, G, B }");
        assertEquals("7", out());
    }

    @Test
    public void charAndIntSwitchConstantsInterchange() {
        execute("int i = 97; System.out.println(switch (i) { case 'a' -> 1; default -> 0; });"
                + "char c = 'a'; System.out.println(switch (c) { case 97 -> 2; default -> 0; });");
        assertEquals("1\n2", out());
    }

    @Test
    public void illegalPatternLabelShapesAreRejected() {
        // multiple patterns
        assertThrows(RuntimeException.class, () -> executeWithTypes(
                "System.out.println(switch ((Object) new A(1)) { case A x, B y -> \"x\"; });",
                " sealed interface S permits A, B {} record A(int x) implements S {}"
                        + " record B(int y) implements S {}"));
        // guard without pattern
        assertThrows(RuntimeException.class, () -> execute(
                "int i = 1; System.out.println(switch (i) { case 1 when true -> 1; default -> 0; });"));
        // top-level var pattern
        assertThrows(RuntimeException.class, () -> execute(
                "Object o = \"x\"; System.out.println(switch (o) { case var p -> 1; default -> 0; });"));
        // unconditional pattern + default
        assertThrows(RuntimeException.class, () -> execute(
                "Object o = \"x\"; System.out.println(switch (o) { case Object p -> 1; default -> 0; });"));
        // mixed arrow/colon
        assertThrows(RuntimeException.class, () -> execute(
                "int i = 1; switch (i) { case 1 -> System.out.println(1);"
                        + " case 2: System.out.println(2); }"));
    }

    // ------------------------------------------------------------------
    // Static initialization of interface/enum/record + key isolation (B5/B6)
    // ------------------------------------------------------------------

    @Test
    public void interfaceConstantsAreInitialized() {
        executeWithTypes("System.out.println(I.MAX + \" \" + I.NAME + \" \" + I.DOUBLE);",
                " interface I { int MAX = 10; String NAME = \"n\"; int DOUBLE = MAX * 2; }");
        assertEquals("10 n 20", out());
    }

    @Test
    public void enumStaticFieldsAndBlocksRun() {
        executeWithTypes("System.out.println(E.v + \" \" + E.A);",
                " enum E { A; static int v = 7; static { v = v * 2; } }");
        assertEquals("14 A", out());
    }

    @Test
    public void recordStaticFieldsAndBlocksRun() {
        executeWithTypes("System.out.println(R.count + \" \" + new R(1).v());",
                " record R(int v) { static int count = 5;"
                        + " static { count = count * 3; } }");
        assertEquals("15 1", out());
    }

    @Test
    public void staticFieldsOfEquallyNamedNestedClassesAreIsolated() {
        interpreter.load(new Source("Types.java", "class O1 { static class A { static int v = 10; } }"
                + " class O2 { static class A { static int v = 20; } }"));
        execute("System.out.println(O2.A.v); System.out.println(O1.A.v);"
                + "System.out.println(O2.A.v);");
        assertEquals("20\n10\n20", out());
    }

    @Test
    public void failedInitializationMarksClassErroneous() {
        interpreter.load(new Source("Types.java", "class Bad { static int x = 5;"
                + " static { if (true) { throw new RuntimeException(\"boom\"); } } }"));
        execute("try { System.out.println(Bad.x); }"
                + "catch (Throwable e) { System.out.println(\"first\"); }"
                + "try { System.out.println(Bad.x); }"
                + "catch (Throwable e) { System.out.println(e.getClass().getSimpleName()); }");
        assertEquals("first\nNoClassDefFoundError", out());
    }

    // ------------------------------------------------------------------
    // Concurrency (B7)
    // ------------------------------------------------------------------

    @Test
    public void classInitializationIsThreadSafe() {
        executeWithTypes(
                "Runnable r = () -> System.out.println(\"v=\" + Slow.v);"
                        + "Thread t1 = new Thread(r); Thread t2 = new Thread(r);"
                        + "t1.start(); t2.start(); t1.join(); t2.join();",
                " static class Slow { static int v;"
                        + " static { try { Thread.sleep(30); } catch (Exception e) { } v = 42; } }");
        String[] lines = out().split("\\n");
        assertEquals(2, lines.length, out());
        assertEquals("v=42", lines[0]);
        assertEquals("v=42", lines[1]);
    }

    @Test
    public void labeledLoopsAreThreadSafe() {
        execute(
                "Runnable r = () -> { int sum = 0;"
                        + " for (int i = 0; i < 100; i++) { sum += work(); }"
                        + " System.out.println(\"ok=\" + sum); };"
                        + "Thread t1 = new Thread(r); Thread t2 = new Thread(r);"
                        + "t1.start(); t2.start(); t1.join(); t2.join();"
                        + "} static int work() { int sum = 0;"
                        + " outer: for (int i = 0; i < 3; i++) {"
                        + "   for (int j = 0; j < 3; j++) { if (j == 1) continue outer; sum++; } }"
                        + " return sum; ");
        String[] lines = out().split("\\n");
        assertEquals(2, lines.length, out());
        assertEquals("ok=300", lines[0]);
        assertEquals("ok=300", lines[1]);
    }

    // ------------------------------------------------------------------
    // Shadowing / anonymous classes (M5/M8)
    // ------------------------------------------------------------------

    @Test
    public void localAndPatternVariablesShadowStaticFields() {
        execute(
                "System.out.println(local()); System.out.println(guard());"
                        + "} static String s = \"FIELD\";"
                        + " static String local() { String s = \"local\"; return s; }"
                        + " static String guard() {"
                        + "   return switch ((Object) \"abcdef\") {"
                        + "     case String s when s.length() > 2 -> s;"
                        + "     default -> \"d\"; }; ");
        assertEquals("local\nabcdef", out());
    }

    @Test
    public void anonymousClassMembersInitializeInSourceOrderWithThis() {
        executeWithTypes(
                "Object o = new Object() {"
                        + "  int init() { return 10; }"
                        + "  int x = init() + 1;"
                        + "  { System.out.println(\"block:\" + x); x = x + 1; }"
                        + "  int y = init() + 2;"
                        + "  { System.out.println(\"block2:\" + x + \",\" + y); }"
                        + "};",
                "");
        assertEquals("block:11\nblock2:12,12", out());
    }

    // ------------------------------------------------------------------
    // Array / record patterns (M1/M2/M13)
    // ------------------------------------------------------------------

    @Test
    public void referenceArrayTypePatternMatches() {
        execute("Object o = new String[]{\"a\", \"b\"};"
                + "System.out.println(switch (o) { case String[] xs -> xs.length;"
                + " default -> -1; });"
                + "Object n = new int[]{1, 2, 3};"
                + "System.out.println(switch (n) { case int[] xs -> xs.length; default -> -1; });");
        assertEquals("2\n3", out());
    }

    @Test
    public void illegalDeconstructionPatternsFailLoudly() {
        execute("try { Object o = \"abc\";"
                + " System.out.println(switch (o) { case String(int n) -> n; default -> 0; }); }"
                + "catch (RuntimeException e) { System.out.println(\"not-record\"); }"
                + "try { Object p = new P(1, 2);"
                + " System.out.println(switch (p) { case P(int x) -> x; default -> 0; }); }"
                + "catch (RuntimeException e) { System.out.println(\"bad-arity\"); }");
        assertEquals("not-record\nbad-arity", out());
    }

    @Test
    public void recordPatternUsesAccessorsNotFields() {
        executeWithTypes(
                "Object p = new P(5);"
                        + "System.out.println(switch (p) { case P(int v) -> v; });",
                " record P(int x) { public int x() { return x + 100; } }");
        assertEquals("105", out());
    }

    // ------------------------------------------------------------------
    // Reflection fidelity / exception propagation (M10/M12)
    // ------------------------------------------------------------------

    @Test
    public void implicitDefaultConstructorAppearsInConstructorList() {
        executeWithTypes("System.out.println(Plain.class.getDeclaredConstructors().length);",
                " class Plain { }");
        assertEquals("1", out());
    }

    @Test
    public void nestedScriptClassUsesBinaryNameAndRoundTrips() {
        executeWithTypes(
                "System.out.println(Outer.Inner.class.getName());"
                        + "System.out.println(Outer.Inner.class.getSimpleName());"
                        + "System.out.println(Class.forName(Outer.Inner.class.getName()) != null);",
                " class Outer { static class Inner { } }");
        assertEquals("Outer$Inner\nInner\ntrue", out());
    }

    @Test
    public void hostNumberFormatExceptionIsCatchable() {
        execute("try { Integer.parseInt(\"xx\"); }"
                + "catch (NumberFormatException e) { System.out.println(\"caught\"); }");
        assertEquals("caught", out());
    }

    // ------------------------------------------------------------------
    // Analyzer / API compatibility (M4/M11)
    // ------------------------------------------------------------------

    @Test
    public void lintAcceptsFullyQualifiedCalls() {
        Analysis result = interpreter.lint(new Source("T.java", "public class T { public static void main(String[] a) {"
                        + " System.out.println(java.util.Arrays.asList(1, 2).size()); } }"));
        assertFalse(result.hasErrors(), String.valueOf(result.errors()));
    }

    @Test
    public void abstractVisitorStillWorksWithoutPatternOverride() {
        // Source compatibility: newly supported AST nodes must not be abstract methods
        // on the public visitor interface.
        AbstractASTVisitor<Object> visitor = new AbstractASTVisitor<>() {};
        assertNull(visitor.visitPattern(null));
        assertNull(visitor.visitInitializerBlock(null));
    }
}
