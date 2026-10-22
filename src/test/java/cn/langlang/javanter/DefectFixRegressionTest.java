package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaInterpreter;
import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptClassBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for the defect list found by the semantic audit.
 *
 * <p>Every test here failed (or silently produced a wrong result) before the fix, so
 * each one pins a specific piece of Java semantics: class initialization, nested
 * types, numeric widening, method-reference dispatch, fully-qualified names and the
 * reflection/API surface.</p>
 */
public class DefectFixRegressionTest {

    private JavaInterpreter interpreter;
    private ByteArrayOutputStream output;
    private PrintStream originalOut;

    @BeforeEach
    public void setUp() {
        interpreter = new JavaInterpreter();
        interpreter.enableLombokStyleAnnotations();
        output = new ByteArrayOutputStream();
        originalOut = System.out;
        System.setOut(new PrintStream(output));
    }

    @AfterEach
    public void tearDown() {
        System.setOut(originalOut);
    }

    private String run(String source) {
        interpreter.execute(source);
        return output.toString().trim();
    }

    private String runMain(String source) {
        interpreter.load(source, "Test.java");
        interpreter.runMain();
        return output.toString().trim();
    }

    // ------------------------------------------------------------------
    // Class initialization
    // ------------------------------------------------------------------

    @Test
    public void staticFieldCanReferenceEarlierStaticField() {
        // Used to recurse into initializeClass until StackOverflowError.
        String out = run("public class T { static int a = 1; static int b = a + 1;"
                + " public static void main(String[] args) { System.out.println(a + \" \" + b); } }");
        assertEquals("1 2", out);
    }

    @Test
    public void staticFieldInitializerCanCallStaticMethod() {
        String out = run("public class T { static int a = init();"
                + " static int init() { return 7; }"
                + " public static void main(String[] args) { System.out.println(a); } }");
        assertEquals("7", out);
    }

    @Test
    public void staticBlockExecutesInSourceOrderWithFieldInitializers() {
        // Multi-line on purpose: initializer ordering is source-position based.
        String out = run(String.join("\n",
                "public class T {",
                "  static int a = 1;",
                "  static { System.out.print(\"block1 \" + a + \" \"); a = 2; }",
                "  static int b = a + 10;",
                "  static { System.out.print(\"block2 \" + b + \" \"); }",
                "  public static void main(String[] args) { System.out.println(\"a=\" + a + \" b=\" + b); }",
                "}"));
        assertEquals("block1 1 block2 12 a=2 b=12", out);
    }

    @Test
    public void staticBlockOfMainClassRunsBeforeMain() {
        String out = run("public class T { static { System.out.println(\"init\"); }"
                + " public static void main(String[] args) { System.out.println(\"main\"); } }");
        assertEquals("init\nmain", out);
    }

    @Test
    public void instanceBlockRunsBeforeConstructorBody() {
        String out = run("public class T {"
                + " { System.out.println(\"instance\"); }"
                + " T() { System.out.println(\"ctor\"); }"
                + " public static void main(String[] args) { new T(); } }");
        assertEquals("instance\nctor", out);
    }

    @Test
    public void primitiveInstanceFieldsGetJavaDefaults() {
        String out = run("public class T { int i; boolean b; double d; String s;"
                + " public static void main(String[] args) { T t = new T();"
                + " System.out.println(t.i + \" \" + t.b + \" \" + t.d + \" \" + t.s); } }");
        assertEquals("0 false 0.0 null", out);
    }

    @Test
    public void instanceFieldInitializerCanCallInstanceMethod() {
        String out = run("public class T { int calc() { return 5; } int x = calc() + 1;"
                + " public static void main(String[] args) { System.out.println(new T().x); } }");
        assertEquals("6", out);
    }

    @Test
    public void staticFieldReadThroughClassNameTriggersInitialization() {
        String out = run("public class T { public static void main(String[] args) { System.out.println(Cfg.v); } }"
                + " class Cfg { static int v = 5; static { v = v + 1; } }");
        assertEquals("6", out);
    }

    // ------------------------------------------------------------------
    // Nested types
    // ------------------------------------------------------------------

    @Test
    public void nestedEnumIsRegisteredAndUsable() {
        String out = run("public class T { enum Color { RED, GREEN }"
                + " public static void main(String[] args) { Color c = Color.GREEN;"
                + " switch (c) { case RED: System.out.println(\"r\"); break;"
                + " case GREEN: System.out.println(\"g\"); break; } } }");
        assertEquals("g", out);
    }

    @Test
    public void nestedRecordIsRegisteredAndUsable() {
        String out = run("public class T { record Point(int x, int y) { int sum() { return x + y; } }"
                + " public static void main(String[] args) { Point p = new Point(2, 3);"
                + " System.out.println(p.sum() + \" \" + p); } }");
        assertEquals("5 Point[x=2, y=3]", out);
    }

    @Test
    public void nestedInterfaceStaticAndDefaultMethodsWork() {
        String out = run("public class T {"
                + " interface I { static int f() { return 5; } default int g() { return 6; } }"
                + " static class Impl implements I {}"
                + " public static void main(String[] args) { System.out.println(I.f() + new Impl().g()); } }");
        assertEquals("11", out);
    }

    @Test
    public void nestedAnnotationTypeIsRegistered() {
        String out = run("public class T { @interface Tag { String value(); }"
                + " public static void main(String[] args) {"
                + " System.out.println(T.class.getDeclaredClasses().length); } }");
        assertEquals("1", out);
    }

    @Test
    public void nestedTypeMemberIsAccessibleThroughEnclosingTypeName() {
        String out = run("public class T { static class Helper { static int V = 9; }"
                + " public static void main(String[] args) { System.out.println(T.Helper.V); } }");
        assertEquals("9", out);
    }

    @Test
    public void nestedTypesSharePrivateAccessWithEnclosingClass() {
        String out = run("public class T { static class Hidden { private static int secret() { return 3; } }"
                + " public static void main(String[] args) { System.out.println(Hidden.secret()); } }");
        assertEquals("3", out);
    }

    // ------------------------------------------------------------------
    // Numeric widening
    // ------------------------------------------------------------------

    @Test
    public void longDeclarationWidensIntLiteral() {
        String out = run("public class T { public static void main(String[] args) {"
                + " long total = 0; for (int i = 0; i < 100000; i++) { total += i; }"
                + " System.out.println(total); } }");
        assertEquals("4999950000", out);
    }

    @Test
    public void longAssignmentAfterDeclarationWidensIntLiteral() {
        String out = run("public class T { public static void main(String[] args) {"
                + " long c; c = 0; c = c + 2000000000; c = c + 2000000000;"
                + " System.out.println(c); } }");
        assertEquals("4000000000", out);
    }

    @Test
    public void longParametersWidenArguments() {
        String out = run("public class T { static long twice(long v) { return v * 2; }"
                + " public static void main(String[] args) { System.out.println(twice(2000000000)); } }");
        assertEquals("4000000000", out);
    }

    @Test
    public void charParticipatesInNumericWidening() {
        String out = run("public class T { public static void main(String[] args) {"
                + " int code = 'A'; System.out.println(code); } }");
        assertEquals("65", out);
    }

    // ------------------------------------------------------------------
    // Method resolution and method references
    // ------------------------------------------------------------------

    @Test
    public void userStaticMethodIsNotShadowedByMathStaticImport() {
        String out = run("public class T {"
                + " static int max(int a, int b) { return a * 100 + b; }"
                + " static int abs(int a) { return -999; }"
                + " public static void main(String[] args) {"
                + " System.out.println(max(3, 5) + \" \" + abs(-7)); } }");
        assertEquals("305 -999", out);
    }

    @Test
    public void methodReferenceWorksInListForEach() {
        String out = run("import java.util.*; public class T { public static void main(String[] args) {"
                + " List<String> names = Arrays.asList(\"a\", \"b\");"
                + " names.forEach(System.out::println); } }");
        assertEquals("a\nb", out);
    }

    @Test
    public void methodReferenceWorksInStreamMapAndFilter() {
        String out = run("import java.util.*; public class T {"
                + " static String upper(String s) { return s.toUpperCase(); }"
                + " public static void main(String[] args) {"
                + " Arrays.asList(\"a\", \"bb\", \"ccc\").stream()"
                + "   .filter(s -> s.length() > 1).map(T::upper).forEach(System.out::println); } }");
        assertEquals("BB\nCCC", out);
    }

    @Test
    public void typeMethodReferenceComparesUnboundReceiver() {
        String out = run("import java.util.*; public class T { public static void main(String[] args) {"
                + " List<String> names = new ArrayList<>(Arrays.asList(\"b\", \"a\"));"
                + " names.sort(String::compareTo); System.out.println(names); } }");
        assertEquals("[a, b]", out);
    }

    @Test
    public void hostConstructorReferenceCreatesInstance() {
        String out = run("import java.util.*; public class T { public static void main(String[] args) {"
                + " Supplier<Object> s = ArrayList::new;"
                + " System.out.println(s.get().getClass().getSimpleName()); } }");
        assertEquals("ArrayList", out);
    }

    @Test
    public void scriptConstructorReferenceCreatesInstance() {
        String out = run("public class T { static class Box { String hi() { return \"hi\"; } }"
                + " public static void main(String[] args) {"
                + " java.util.function.Supplier<Object> s = Box::new;"
                + " System.out.println(((Box) s.get()).hi()); } }");
        assertEquals("hi", out);
    }

    // ------------------------------------------------------------------
    // Fully-qualified names
    // ------------------------------------------------------------------

    @Test
    public void fullyQualifiedStaticCallWorks() {
        String out = run("public class T { public static void main(String[] args) {"
                + " System.out.println(java.util.Arrays.asList(1, 2).size()); } }");
        assertEquals("2", out);
    }

    @Test
    public void fullyQualifiedCollectorWorks() {
        String out = run("public class T { public static void main(String[] args) {"
                + " System.out.println(java.util.Arrays.asList(1, 2, 3).stream()"
                + "   .map(x -> x * 2).collect(java.util.stream.Collectors.toList())); } }");
        assertEquals("[2, 4, 6]", out);
    }

    @Test
    public void fullyQualifiedClassLiteralWorks() {
        String out = run("public class T { public static void main(String[] args) {"
                + " System.out.println(java.time.DayOfWeek.values().length); } }");
        assertEquals("7", out);
    }

    // ------------------------------------------------------------------
    // Standard library overloads
    // ------------------------------------------------------------------

    @Test
    public void stringCharOverloadsAreResolved() {
        String out = run("public class T { public static void main(String[] args) {"
                + " String s = \"Hello World\";"
                + " System.out.println(s.indexOf('o') + \" \" + s.lastIndexOf('o')"
                + "   + \" \" + s.replace('l', 'L')); } }");
        assertEquals("4 7 HeLLo WorLd", out);
    }

    @Test
    public void characterStaticMethodsUseCharOverload() {
        String out = run("public class T { public static void main(String[] args) {"
                + " System.out.println(Character.isDigit('5') + \" \" + Character.isLetter('A')); } }");
        assertEquals("true true", out);
    }

    // ------------------------------------------------------------------
    // API and reflection surface
    // ------------------------------------------------------------------

    @Test
    public void apiInvokeStaticMethodSupportsScriptMethods() {
        interpreter.load("public class T { public static int twice(int x) { return x * 2; } }", "T.java");
        assertEquals(42, interpreter.invokeStaticMethod("T", "twice", 21));
    }

    @Test
    public void implicitDefaultConstructorIsVisibleToReflection() throws Exception {
        String out = run("public class T { public static void main(String[] args) throws Exception {"
                + " Class<?> c = new Plain().getClass();"
                + " System.out.println(c.getDeclaredConstructor().newInstance().getClass().getSimpleName()); } }"
                + " class Plain { }");
        assertEquals("Plain", out);
    }

    @Test
    public void scriptStaticMethodCanBeInvokedThroughReflection() {
        String out = run("public class T { static int value() { return 4; }"
                + " public static void main(String[] args) throws Exception {"
                + " java.lang.reflect.Method m = T.class.getDeclaredMethod(\"value\");"
                + " System.out.println(m.invoke(null)); } }");
        assertEquals("4", out);
    }

    // ------------------------------------------------------------------
    // Exceptions and control flow
    // ------------------------------------------------------------------

    @Test
    public void assertionErrorCanBeCaughtByScriptCode() {
        String out = run("public class T { public static void main(String[] args) {"
                + " try { assert false : \"boom\"; } catch (AssertionError e) {"
                + " System.out.println(\"caught \" + e.getMessage()); } System.out.println(\"done\"); } }");
        assertEquals("caught boom\ndone", out);
    }

    @Test
    public void labeledContinueTargetsOuterLoop() {
        String out = run("public class T { public static void main(String[] args) {"
                + " outer: for (int i = 0; i < 3; i++) {"
                + "   for (int j = 0; j < 3; j++) { if (j == 1) continue outer; }"
                + "   System.out.println(\"unreachable\"); }"
                + " System.out.println(\"done\"); } }");
        assertEquals("done", out);
    }

    @Test
    public void readingFieldOfNullThrowsInsteadOfReturningNull() {
        assertThrows(RuntimeException.class, () -> run(
                "public class T { static String s;"
                + " public static void main(String[] args) { System.out.println(s.length()); } }"));
    }

    @Test
    public void unknownHostFieldThrowsInsteadOfReturningNull() {
        assertThrows(RuntimeException.class, () -> run(
                "public class T { public static void main(String[] args) {"
                + " System.out.println(\"x\".doesNotExist); } }"));
    }

    // ------------------------------------------------------------------
    // Guard rails
    // ------------------------------------------------------------------

    @Test
    public void statementExecutorOverridesInitializerBlockDispatch() throws Exception {
        // The original defect was a visitor that silently no-op'd initializer blocks.
        // The execution visitor must keep an explicit override (guarded structurally,
        // while AbstractASTVisitor stays source-compatible for external visitors).
        java.lang.reflect.Method method = cn.langlang.javanter.interpreter.executor.StatementExecutor.class
                .getMethod("visitInitializerBlock", InitializerBlock.class);
        assertNotEquals(AbstractASTVisitor.class, method.getDeclaringClass());
    }

    @Test
    public void programmaticStaticFieldIsVisibleToScripts() {
        JavaInterpreter local = new JavaInterpreter();
        cn.langlang.javanter.runtime.model.ScriptClass config =
                local.getGlobalEnvironment().registerClass("Cfg");
        ScriptClassBuilder.registerStaticField(config, "count", 7);
        local.execute("public class T { public static void main(String[] args) {"
                + " System.out.println(Cfg.count); } }");
        assertEquals("7", output.toString().trim());
    }

    @Test
    public void nestedTypeListIsExposedForReflection() {
        JavaInterpreter local = new JavaInterpreter();
        local.load("public class Outer { static class A { } enum B { X } record C(int v) { } }",
                "Outer.java");
        ScriptClass outer = local.getClass("Outer");
        assertNotNull(outer);
        assertEquals(3, outer.getNestedTypes().size());
        assertNotNull(outer.getNestedType("A"));
        assertNotNull(outer.getNestedType("B"));
        assertNotNull(outer.getNestedType("C"));
    }
}
