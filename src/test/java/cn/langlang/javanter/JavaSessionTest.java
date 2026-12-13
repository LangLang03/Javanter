package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.api.Source;
import cn.langlang.javanter.api.SyntaxException;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import static org.junit.jupiter.api.Assertions.*;

class JavaSessionTest {
    private final JavaSession session = new JavaSession();

    @Test
    void expressionsUseExplicitBindingsAndRequireEndOfInput() {
        session.bind("base", 20).function("twice", args -> 2 * (int) args.get(0));
        assertEquals(42, session.eval("twice(base + 1)"));
        assertThrows(SyntaxException.class, () -> session.eval("++base; ++base"));
        assertEquals(20, session.binding("base"));
        assertThrows(IllegalArgumentException.class, () -> session.binding("missing"));
    }

    @Test
    void snippetsKeepNullsAndReturnOnlyTheOuterScope() {
        var inputs = new HashMap<String, Object>();
        inputs.put("x", 4);
        inputs.put("absent", null);
        var result = session.snippet("x++; { int hidden = 2; } String s = null; return x;", inputs);
        assertEquals(5, result.value());
        assertEquals(4, inputs.get("x"));
        assertNull(result.variable("absent", String.class));
        assertNull(result.variable("s", String.class));
        assertFalse(result.variables().containsKey("hidden"));
        assertThrows(IllegalArgumentException.class, () -> result.variable("missing", Integer.class));
        assertThrows(ClassCastException.class, () -> result.variable("x", String.class));
        assertThrows(UnsupportedOperationException.class, () -> result.variables().clear());
        assertThrows(IllegalArgumentException.class, () -> session.binding("x"));
    }

    @Test
    void sourceClassificationIgnoresStringsCommentsAndClassLiterals() {
        session.load("class Script { static int value() { return 7; } }");
        assertEquals("import java.time.*;String", session.execute("""
                // class Dummy {}
                String s = "import java.time.*;";
                return s + String.class.getSimpleName();
                """));
        assertEquals(7, session.callStatic("Script", "value"));
        assertEquals(3, session.snippet("import static java.lang.Integer.parseInt; return parseInt(\"3\");").value());
    }

    @Test
    void failuresLeaveNoLocalsInTheNextCall() {
        session.bind("x", 1);
        assertThrows(ArithmeticException.class, () -> session.snippet("int y = 1 / 0;", Map.of("x", 3)));
        assertEquals(1, session.eval("x"));
        assertThrows(RuntimeException.class, () -> session.eval("y"));
        assertEquals(3, session.snippet("return x + 2;").value());
    }

    @Test
    void diagnosticsAreImmutableAndCarryOriginalCoordinates() {
        var report = session.lint(new Source("Bad.java", "\nint n = missing;"));
        assertTrue(report.hasErrors());
        assertEquals(2, report.errors().get(0).line());
        assertEquals("Bad.java", report.errors().get(0).fileName());
        assertThrows(UnsupportedOperationException.class, () -> report.errors().clear());
        assertFalse(session.lint("int n = 1;").hasErrors());
        assertTrue(report.hasErrors());
        assertEquals("<input>", session.lint("int n = missing;").errors().get(0).fileName());
    }

    @Test
    void loadingUsesSourceOrderAndKeepsEntryAndArgumentsBound() {
        var first = session.load("""
                package demo;
                class Other { }
                class App extends Base {
                    static String main(String[] args) { return args[0] + suffix(); }
                }
                class Base { static String suffix() { return "!"; } }
                """);
        assertEquals("demo.App", first.entryPoint().orElseThrow());
        var second = session.load("class Next {} ");
        assertEquals("Next", session.type("Next").getQualifiedName());
        assertTrue(second.entryPoint().isEmpty());
        assertThrows(IllegalStateException.class, second::run);
        assertEquals("ok!", first.run("ok"));
        assertEquals("go!", session.main("demo.App").run("go"));
    }

    @Test
    void retainedProgramsKeepIndependentStaticStateAfterReload() {
        String code = "class App { static int n; static int main(String[] args) { return ++n; } }";
        var old = session.load(code);
        assertEquals(1, old.run());
        var replacement = session.load(code);
        assertEquals(1, replacement.run());
        assertEquals(2, old.run());
        assertEquals(2, replacement.run());
    }

    @Test
    void importsAreLexicalAcrossFiles() {
        session.load("import java.util.Date; class A { static String type() { return Date.class.getName(); } }");
        session.load("import java.sql.Date; class B { static String type() { return Date.class.getName(); } }");
        assertEquals("java.util.Date", session.callStatic("A", "type"));
        assertEquals("java.sql.Date", session.callStatic("B", "type"));
    }

    @Test
    void failedLinkDoesNotPublishPartialTypes() {
        assertThrows(IllegalArgumentException.class,
                () -> session.load("class Early {} class A extends B {} class B extends A {}"));
        assertThrows(IllegalArgumentException.class, () -> session.type("Early"));
        assertThrows(IllegalArgumentException.class, () -> session.load("class A {} class A {}"));
        session.load("class A { int f() { return 1; } }");
        assertThrows(IllegalArgumentException.class, () -> session.callStatic("A", "f"));
        assertEquals(1, session.construct("A").invokeMethod("f"));
    }

    @Test
    void objectInvocationFollowsTheOwningSessionAcrossThreads() throws Exception {
        String type = "class Item { public String toString() { return label; } }";
        session.bind("label", "first").load(type);
        var item = session.construct("Item");
        new JavaSession().bind("label", "second").load(type);
        assertEquals("first", item.toString());
        var result = new FutureTask<>(() -> item.invokeMethod("toString"));
        new Thread(result).start();
        assertEquals("first", result.get());
    }

    @Test
    void reentrantCallbacksRestoreTheCallerEvenOnFailure() {
        session.bind("x", 4).function("callback", args -> {
            assertThrows(ArithmeticException.class, () -> session.eval("1 / 0"));
            return session.eval("x");
        });
        assertEquals(9, session.snippet("int x = 5; return callback() + x;").value());
    }

    @Test
    void scriptStackFramesKeepFilesAndUnwindOnFailure() {
        session.load(new Source("A.java", "class A { static void fail() { int x = 1 / 0; } }"));
        session.load(new Source("B.java", "class B { static void run() { A.fail(); } }"));
        var failure = assertThrows(InterpreterException.class, () -> session.callStatic("B", "run"));
        var frames = failure.getInterpreterStackTrace();
        assertEquals(List.of("A.java", "B.java"), frames.stream().map(f -> f.getFileName()).toList());
        var second = assertThrows(InterpreterException.class, () -> session.callStatic("A", "fail"));
        assertEquals(1, second.getInterpreterStackTrace().size());
    }
}
