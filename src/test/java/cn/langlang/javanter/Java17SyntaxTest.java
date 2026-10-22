package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaInterpreter;
import cn.langlang.javanter.lexer.Lexer;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.parser.Parser;
import org.junit.jupiter.api.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Java 17 syntax coverage.
 *
 * <p>Each test covers a Java 9–17 language construct that used to be rejected by the
 * lexer/parser (or executed incorrectly): text-block/literal forms, sealed types,
 * records with compact/explicit constructors and instance methods, try-with-resources
 * forms, multi-variable {@code for}, explicit generic invocations, intersection casts,
 * lambda parameter modifiers, pattern matching for {@code instanceof}, and
 * script-class reflection.</p>
 */
public class Java17SyntaxTest {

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

    private String runWithHelpers(String testBody, String helperTypes) {
        interpreter.execute("public class Test { public static void main(String[] args) {"
                + testBody + "} }" + helperTypes);
        return outputStream.toString().trim();
    }

    private void assertParses(String source) {
        assertDoesNotThrow(() -> {
            List<Token> tokens = new Lexer(source).scanTokens();
            new Parser(tokens).parseCompilationUnit();
        }, "Expected Java 17 source to parse: " + source);
    }

    private void assertParseFails(String source) {
        assertThrows(Throwable.class, () -> {
            List<Token> tokens = new Lexer(source).scanTokens();
            new Parser(tokens).parseCompilationUnit();
        }, "Expected source to be rejected: " + source);
    }

    // ---------------- lexical literals ----------------

    @Test
    public void testHexFloatingPointAndFloatSuffixes() {
        assertEquals("12.0\n1.5\n2.0\n3.0\n1.0", run(
            "System.out.println(0x1.8p3);"
            + "System.out.println(1.5f);"
            + "System.out.println(2f);"
            + "System.out.println(3D);"
            + "System.out.println(1.);"));
    }

    @Test
    public void testOctalAndSpaceEscapes() {
        assertEquals("255\n255\na b", run(
            "System.out.println((int)'\\377');"
            + "System.out.println(Integer.parseInt(\"377\", 8));"
            + "System.out.println(\"a\\sb\");"));
    }

    @Test
    public void testUnicodeEscapesAreTranslatedBeforeLexing() {
        assertEquals("1", run("\\u0069nt n = 1; System.out.println(n);"));
    }

    @Test
    public void testTextBlockRuntimeValue() {
        String output = run("String s = \"\"\"\n"
                + "    hello\n"
                + "    world\\s!\n"
                + "    \"\"\";"
                + "System.out.println(s.replace(\"\\n\", \"|\"));");
        // JLS 15.8.2: content ends with the newline preceding the closing delimiter.
        assertEquals("hello|world !|", output);
    }

    @Test
    public void testContextualKeywordsAsIdentifiers() {
        assertEquals("15", run(
            "int var = 1; int yield = 2; int record = 3; int sealed = 4; int permits = 5;"
            + "System.out.println(var + yield + record + sealed + permits);"));
    }

    // ---------------- sealed types ----------------

    @Test
    public void testSealedAndNonSealedDeclarations() {
        assertParses("sealed class S permits A, B {} final class A extends S {} non-sealed class B extends S {}");
        assertParses("sealed interface I permits J {} sealed interface J extends I permits K {}"
                + " final class K implements J {}");
        assertEquals("true\ntrue", run(
            "sealed class S permits A {} non-sealed class A extends S {} final class B extends A {}"
            + "System.out.println(new B() instanceof S);"
            + "System.out.println(new A() instanceof S);"));
    }

    // ---------------- records ----------------

    @Test
    public void testRecordCompactConstructor() {
        assertEquals("3", runWithHelpers(
            "System.out.println(new R(3).v());",
            "record R(int v) { R { if (v < 0) throw new IllegalArgumentException(); } }"));
    }

    @Test
    public void testRecordExplicitCanonicalConstructor() {
        assertEquals("2", runWithHelpers(
            "System.out.println(new R(1).v());",
            "record R(int v) { R(int v) { this.v = v + 1; } }"));
    }

    @Test
    public void testRecordInstanceMethodAndAccessorOverride() {
        assertEquals("8\n20", runWithHelpers(
            "R r = new R(4); System.out.println(r.twice()); System.out.println(r.v());",
            "record R(int v) { int twice() { return v * 2; } public int v() { return v * 5; } }"));
    }

    @Test
    public void testRecordVarArgsComponent() {
        assertEquals("3\n6", runWithHelpers(
            "R r = new R(1, 2, 3);"
            + "System.out.println(r.xs().length);"
            + "System.out.println(r.xs()[0] + r.xs()[1] + r.xs()[2]);",
            "record R(int... xs) { }"));
    }

    @Test
    public void testRecordGenericAndInterfaceImplements() {
        assertEquals("a\n3", runWithHelpers(
            "R<String> r = new R<>(\"a\");"
            + "System.out.println(r.get());"
            + "System.out.println(new S(1, 2).sum());",
            "record R<T>(T t) { T get() { return t; } }"
            + " record S(int a, int b) implements java.lang.Comparable<S> {"
            + "   public int compareTo(S o) { return 0; }"
            + "   int sum() { return a + b; } }"));
    }

    @Test
    public void testLocalRecordDeclaration() {
        assertEquals("6", run(
            "record P(int x, int y) { int sum() { return x + y; } }"
            + "System.out.println(new P(2, 4).sum());"));
    }

    // ---------------- statements ----------------

    @Test
    public void testForWithMultipleInitializersAndUpdates() {
        assertEquals("6", run(
            "int total = 0;"
            + "for (int i = 0, j = 3; i < j; i++, j--) { total += i + j; }"
            + "System.out.println(total);"));
    }

    @Test
    public void testTryWithResourcesVariants() {
        assertEquals("hi\nok\nok", run(
            "java.io.StringWriter w = new java.io.StringWriter();"
            + "try (w) { w.write(\"hi\"); } catch (Exception e) { }"
            + "System.out.println(w.toString());"
            + "try (var a = new java.io.StringReader(\"a\"); var b = new java.io.StringReader(\"b\")) { }"
            + " catch (Exception e) { }"
            + "System.out.println(\"ok\");"
            + "try (var c = new java.io.StringReader(\"c\")) { } catch (Exception e) { }"
            + "System.out.println(\"ok\");"));
    }

    @Test
    public void testSwitchExpressionForms() {
        assertEquals("10\n20\n1\ncaught", run(
            "int a = switch (1) { case 1 -> 10; default -> 20; };"
            + "System.out.println(a);"
            + "int b = switch (2) { case 1 -> { yield 1; } default -> { yield 20; } };"
            + "System.out.println(b);"
            + "int c = switch (3) { case 1, 2, 3 -> 1; default -> 0; };"
            + "System.out.println(c);"
            + "try { int d = switch (1) { case 1 -> throw new RuntimeException(\"x\");"
            + " default -> 0; }; } catch (RuntimeException e) { System.out.println(\"caught\"); }"));
    }

    @Test
    public void testSwitchExpressionQualifiedEnumAndConstantLabels() {
        assertEquals("1\n7", runWithHelpers(
            "E e = E.A;"
            + "int a = switch (e) { case E.A -> 1; default -> 0; };"
            + "System.out.println(a);"
            + "int b = switch (3) { case 1 + 2 -> 7; default -> 0; };"
            + "System.out.println(b);",
            "enum E { A, B }"));
    }

    @Test
    public void testInstanceOfPatternIncludingFinalModifier() {
        assertEquals("3\ntrue\n3", run(
            "Object o = \"abc\";"
            + "if (o instanceof final String s) { System.out.println(s.length()); }"
            + "System.out.println(o instanceof String t && t.length() == 3);"
            + "int n = o instanceof String u ? u.length() : 0;"
            + "System.out.println(n);"));
    }

    // ---------------- expressions ----------------

    @Test
    public void testLambdaParameterModifiers() {
        assertEquals("2\n3", run(
            "java.util.function.IntUnaryOperator a = (var v) -> v + 1;"
            + "java.util.function.IntUnaryOperator b = (final int v) -> v + 1;"
            + "System.out.println(a.applyAsInt(1));"
            + "System.out.println(b.applyAsInt(2));"));
    }

    @Test
    public void testExplicitGenericInvocationAndConstructorTypeArguments() {
        interpreter.execute("public class Test {"
            + " static <T> T id(T value) { return value; }"
            + " public static void main(String[] args) {"
            + "  System.out.println(Test.<String>id(\"ok\"));"
            + "  java.util.List<String> l = new <String>java.util.ArrayList<String>();"
            + "  l.add(\"a\");"
            + "  System.out.println(l.size());"
            + "} }");
        assertEquals("ok\n1", outputStream.toString().trim());
    }

    @Test
    public void testIntersectionCast() {
        assertEquals("true\ntrue", run(
            "Object o = (Runnable & java.io.Serializable) () -> { };"
            + "System.out.println(o instanceof Runnable);"
            + "System.out.println(o instanceof java.io.Serializable);"));
    }

    @Test
    public void testPrimitiveAndArrayClassLiterals() {
        assertEquals("[[I\nvoid\nint", run(
            "System.out.println(int[][].class.getName());"
            + "System.out.println(void.class.getName());"
            + "System.out.println(int.class.getSimpleName());"));
    }

    // ---------------- known unsupported (Java 21 / modules) ----------------

    @Test
    public void testModuleDeclarationIsNotSupported() {
        // Module descriptors are outside the interpreter's execution model; make the
        // limitation explicit instead of failing with a confusing parser error.
        assertParseFails("module m { requires java.base; }");
    }

    @Test
    public void testJava21PatternSwitchIsSupported() {
        // Java 21 pattern matching for switch is implemented (see PatternSwitchTest);
        // this used to be rejected as "Java 17 only".
        String out = runWithHelpers(
                "System.out.println(switch ((Object) 7) { case Integer i -> i; default -> 0; });",
                "");
        assertEquals("7", out);
    }
}
