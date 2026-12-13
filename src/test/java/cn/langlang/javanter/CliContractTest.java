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
}
