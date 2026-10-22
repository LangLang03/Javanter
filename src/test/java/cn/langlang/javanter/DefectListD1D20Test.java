package cn.langlang.javanter;

import cn.langlang.javanter.analyzer.StaticAnalyzer;
import cn.langlang.javanter.annotation.AbstractAnnotationProcessor;
import cn.langlang.javanter.annotation.ProcessingContext;
import cn.langlang.javanter.annotation.ProcessingEnvironment;
import cn.langlang.javanter.api.JavaInterpreter;
import cn.langlang.javanter.lexer.Lexer;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.runtime.ClassLoading;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Regression tests for the confirmed defect list D1–D20. */
public class DefectListD1D20Test {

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

    private String out() {
        return output.toString().trim();
    }

    private void execute(String body) {
        interpreter.execute("public class Test { public static void main(String[] args) throws Exception {"
                + body + "} }");
    }

    // ---------------------------------------------------------------- D1/D2/D17

    @Test
    public void importedHostClassResolvesInAllTypePositions() {
        interpreter.execute("import cn.langlang.javanter.api.JavaInterpreter;"
                + "public class T { public static void main(String[] args) {"
                + " JavaInterpreter in = new JavaInterpreter();"
                + " System.out.println(JavaInterpreter.class.getSimpleName());"
                + " Object o = in;"
                + " System.out.println(o instanceof JavaInterpreter);"
                + "} }");
        assertEquals("JavaInterpreter\ntrue", out());
    }

    @Test
    public void unresolvedInstanceOfTypeFailsLoudly() {
        assertThrows(RuntimeException.class, () -> execute(
                "Object o = \"x\"; System.out.println(o instanceof NoSuchType);"));
    }

    @Test
    public void lintChecksNewClassLiteralAndInstanceOfTypes() {
        String good = "import cn.langlang.javanter.api.JavaInterpreter;"
                + "public class T { public static void main(String[] a) {"
                + " JavaInterpreter in = new JavaInterpreter();"
                + " System.out.println(JavaInterpreter.class.getSimpleName());"
                + " System.out.println(in instanceof JavaInterpreter); } }";
        assertFalse(interpreter.lint(good, "T.java").hasErrors());

        String bad = "public class T { public static void main(String[] a) {"
                + " NoSuchType t = new NoSuchType();"
                + " System.out.println(t instanceof AlsoMissing); } }";
        StaticAnalyzer.AnalysisResult result = interpreter.lint(bad, "T.java");
        assertTrue(result.hasErrors());
        String report = String.valueOf(result.getErrors());
        assertTrue(report.contains("NoSuchType"));
        assertTrue(report.contains("AlsoMissing"));
    }

    // ---------------------------------------------------------------- D3/D18

    @Test
    public void packageResolutionIsUnifiedAndCoversCommonJdkPackages() {
        assertNotNull(ClassLoading.resolveCommonClass("SimpleDateFormat"));
        assertNotNull(ClassLoading.resolveCommonClass("ArrayList"));
        assertNull(ClassLoading.resolveCommonClass("DefinitelyNotAClass"));
        // No third hard-coded list: importing and using a java.text class lints clean.
        StaticAnalyzer.AnalysisResult result = interpreter.lint(
                "import java.text.SimpleDateFormat;"
                        + "public class T { public static void main(String[] a) {"
                        + " SimpleDateFormat f = new SimpleDateFormat(\"x\");"
                        + " System.out.println(f); } }", "T.java");
        assertFalse(result.hasErrors(), String.valueOf(result.getErrors()));
    }

    // ---------------------------------------------------------------- D4/D5

    @Test
    public void varIsRejectedInLocalClassFieldsAndParameters() {
        RuntimeException field = assertThrows(RuntimeException.class, () -> execute(
                "class Local { var x = 1; }"));
        assertTrue(String.valueOf(field.getMessage()).contains("var"));

        RuntimeException parameter = assertThrows(RuntimeException.class,
                () -> interpreter.execute("public class T { void f(var x) { } }"));
        assertTrue(String.valueOf(parameter.getMessage()).contains("var"));
    }

    @Test
    public void nonFirstThisOrSuperCallFailsLoudly() {
        RuntimeException failure = assertThrows(RuntimeException.class, () -> interpreter.execute(
                "public class T { T() { System.out.println(1); this(2); }"
                        + " T(int x) { } public static void main(String[] a) { new T(); } }"));
        assertTrue(String.valueOf(failure.getMessage()).contains("first statement"));
    }

    // ---------------------------------------------------------------- D6/D7/D8

    @Test
    public void classLikeTextInCommentsAndStringsDoesNotDisableScriptMode() {
        interpreter.execute("// class Foo\nSystem.out.println(\"comment\");");
        assertEquals("comment", out());
        output.reset();
        interpreter.execute("String s = \"class Foo\"; System.out.println(s);");
        assertEquals("class Foo", out());
    }

    @Test
    public void mainClassIsTheFirstClassWithAMainMethod() {
        interpreter.load("class A { } class B { public static void main(String[] args) {"
                + " System.out.println(\"B-ran\"); } }", "Multi.java");
        interpreter.runMain();
        assertEquals("B-ran", out());
    }

    @Test
    public void executeScriptReturnsDeclaredVariables() {
        JavaInterpreter local = new JavaInterpreter();
        var result = local.executeScript("int x = 1; int y = 2; int sum = x + y;",
                Collections.emptyMap());
        assertTrue(result.isSuccess());
        assertTrue(result.getVariables().containsKey("x"));
        assertTrue(result.getVariables().containsKey("y"));
        assertTrue(result.getVariables().containsKey("sum"));
        assertEquals(3, result.getVariables().get("sum"));
    }

    // ---------------------------------------------------------------- D9/D10/D11

    @Test
    public void textBlockMatchesJlsIndentationAndTrailingNewline() {
        execute("String s = \"\"\"\n"
                + "\n"
                + "    hello\n"
                + "    \"\"\";"
                + "System.out.println(s.replace(\"\\n\", \"|\") + \":\" + s.length());");
        // JDK 21 oracle: "\nhello\n" (length 7)
        assertEquals("|hello|:7", out());
    }

    @Test
    public void tokenColumnsAreOneBasedAndTextBlockColumnIsPositive() {
        List<Token> tokens = new Lexer("/* line1\n line2 */ int x = 1;").scanTokens();
        Token intToken = tokens.stream().filter(t -> t.getLexeme().equals("int"))
                .findFirst().orElseThrow();
        assertEquals(11, intToken.getColumn());
        assertEquals(2, intToken.getLine());

        List<Token> block = new Lexer("String s = \"\"\"\n  a\n  b\"\"\";").scanTokens();
        Token textBlock = block.stream()
                .filter(t -> t.getType() == TokenType.STRING_LITERAL).findFirst().orElseThrow();
        assertEquals(12, textBlock.getColumn());
        assertTrue(textBlock.getColumn() >= 1);
    }

    @Test
    public void nonSealedIsAKeyword() {
        assertTrue(TokenType.NON_SEALED.isKeyword());
    }

    // ---------------------------------------------------------------- D12/D13

    @Test
    public void repeatableAnnotationsAreAllProcessed() {
        AtomicInteger processed = new AtomicInteger();
        interpreter.addAnnotationProcessor(new AbstractAnnotationProcessor(
                "Counter", "test", Set.of("Tag"), Set.of(ProcessingContext.TYPE)) {
            @Override
            public void process(ProcessingContext context) {
                processed.incrementAndGet();
            }
        });
        interpreter.execute("public class T { @Tag(\"a\") @Tag(\"b\") @Tag(\"c\") static class Rep {}"
                + " public static void main(String[] args) { System.out.println(\"done\"); } }");
        assertEquals(3, processed.get());
    }

    @Test
    public void elementKindConstantsAreDefinedOnce() {
        assertEquals(ProcessingContext.TYPE, ProcessingEnvironment.Element.TYPE);
        assertEquals(ProcessingContext.TYPE_USE, ProcessingEnvironment.Element.TYPE_USE);
    }

    // ---------------------------------------------------------------- D15

    @Test
    public void dataToStringUsesArrayContents() {
        interpreter.execute("@Data class Arr { private int[] values; }"
                + "public class T { public static void main(String[] args) {"
                + " Arr x = new Arr(); Arr y = new Arr();"
                + " x.setValues(new int[]{1, 2}); y.setValues(new int[]{1, 2});"
                + " System.out.println(x.equals(y));"
                + " System.out.println(x.toString().contains(\"[1, 2]\")); } }");
        assertEquals("true\ntrue", out());
    }

    // ---------------------------------------------------------------- D19/D20

    @Test
    public void lintReportsUnknownUnqualifiedMethods() {
        StaticAnalyzer.AnalysisResult unknown = interpreter.lint(
                "public class T { public static void main(String[] a) { missingMethod(); } }",
                "T.java");
        assertTrue(unknown.hasErrors());

        StaticAnalyzer.AnalysisResult inherited = interpreter.lint(
                "public class T extends Base {"
                        + " public static void main(String[] a) { helper(); } }"
                        + " class Base { static void helper() { } }", "T.java");
        assertFalse(inherited.hasErrors(), String.valueOf(inherited.getErrors()));
    }

    @Test
    public void lintAcceptsColonFallThroughVariables() {
        StaticAnalyzer.AnalysisResult result = interpreter.lint(
                "public class T { public static void main(String[] a) {"
                        + " int k = 1;"
                        + " switch (k) { case 1: int y = 10; System.out.println(y);"
                        + " case 2: System.out.println(y); default: break; } } }", "T.java");
        assertFalse(result.hasErrors(), String.valueOf(result.getErrors()));
    }
}
