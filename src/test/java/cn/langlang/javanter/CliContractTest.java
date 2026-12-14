package cn.langlang.javanter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CliContractTest {
    @TempDir Path directory;
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();

    private int run(String... args) {
        return Main.run(args, new PrintStream(output, true, UTF_8), new PrintStream(errors, true, UTF_8));
    }

    private String source(String name, String text) throws IOException {
        return Files.writeString(directory.resolve(name), text).toString();
    }

    @Test
    void helpAndUsageErrorsAreDistinct() {
        assertEquals(0, run("--help"));
        assertTrue(output.toString(UTF_8).contains("Usage:"));
        assertEquals(0, run("--version"));
        assertEquals(2, run("--unknown"));
        assertEquals(2, run("--main"));
        assertEquals(2, run("--lint"));
        assertTrue(errors.toString(UTF_8).contains("Missing value"));
    }

    @Test
    void lintDoesNotRunTheProgramAndIdentifiesTheFile() throws IOException {
        String throwing = source("Crash.java", "class Crash { static void main(String[] a) { int i = 1 / 0; } }");
        assertEquals(0, run("--lint", throwing));
        assertEquals(1, run(throwing));
        assertTrue(errors.toString(UTF_8).contains("Crash.java"));
        String invalid = source("Bad.java", "int x = missing;");
        assertEquals(1, run("-lint", invalid));
        assertTrue(errors.toString(UTF_8).contains("Bad.java"));
    }

    @Test
    void forwardsUtf8ArgsAndRespectsExplicitEntry() throws IOException {
        String first = source("First.java", "class First { static void main(String[] a) { int i = 1/0; } }");
        String second = source("Second.java", """
                class Second { static void main(String[] a) { assert a[0].equals("中文"); assert a[1].equals("-v"); } }
                """);
        assertEquals(0, run("--main", "Second", first, second, "--", "中文", "-v"), errors.toString(UTF_8));
        assertEquals(1, run(first, second));
        assertEquals(1, run("--main", "Missing", second));
    }

    @Test
    void classLoaderIsRestoredOnSuccessAndFailure() throws IOException {
        var loader = Thread.currentThread().getContextClassLoader();
        String file = source("Test.java", "assert true;");
        assertEquals(0, run("-cp", directory.toString(), file));
        assertSame(loader, Thread.currentThread().getContextClassLoader());
        assertEquals(1, run("--class-path", directory.toString(), file + ".missing"));
        assertSame(loader, Thread.currentThread().getContextClassLoader());
    }

    @Test
    void jointLintAndExecutionAcceptDependenciesInEitherOrder() throws IOException {
        String app = source("App.java", """
                class App extends Base { static void main(String[] args) { assert value() == 42; } }
                """);
        String base = source("Base.java", "class Base { static int value() { return 42; } }");
        assertEquals(0, run("--lint", app, base), errors.toString(UTF_8));
        assertEquals(0, run("--lint", base, app), errors.toString(UTF_8));
        assertEquals(0, run(app, base), errors.toString(UTF_8));
        assertEquals(0, errors.size());
        assertEquals(0, output.size());
    }

    @Test
    void executionAndLintShowTheSameDiagnosticInsteadOfRunningTheFirstStatement() throws IOException {
        String invalid = source("Bad.java", "int n = 1 / 0;\nSystem.out.printlX(1);");
        assertEquals(1, run(invalid));
        String problem = errors.toString(UTF_8);
        assertTrue(problem.contains("Bad.java:2:12: error [SYM003]"), problem);
        assertTrue(problem.contains("System.out.printlX(1);"));
        assertTrue(problem.contains("^"));
        assertFalse(problem.contains("ArithmeticException"));
        errors.reset();
        assertEquals(1, run("--lint", invalid));
        assertEquals(problem, errors.toString(UTF_8));
    }

    @Test
    void separateSyntaxWarningsAndRuntimeFailures() throws IOException {
        String first = source("One.java", "int n = ;");
        String second = source("Two.java", "#");
        String warning = source("Shape.java", "sealed class Shape {}");
        assertEquals(1, run("--lint", first, second, warning));
        assertTrue(errors.toString(UTF_8).contains("[LEX001]"));
        assertTrue(errors.toString(UTF_8).contains("[SYN001]"));
        assertTrue(errors.toString(UTF_8).contains("2 error(s), 1 warning(s)"));
        assertTrue(output.toString(UTF_8).contains("warning [WRN001]"));
        assertEquals(0, run("--lint", warning));
        errors.reset();
        String crash = source("Crash.java", """
                class Crash {
                    static void main(String[] args) {
                        int n = 1 / 0;
                    }
                }
                """);
        assertEquals(1, run(crash));
        assertTrue(errors.toString(UTF_8).contains("[RUN001]: ArithmeticException"));
        assertTrue(errors.toString(UTF_8).contains("Crash.java:3"));
        assertFalse(errors.toString(UTF_8).contains("cn.langlang.javanter.interpreter."));
    }
}
