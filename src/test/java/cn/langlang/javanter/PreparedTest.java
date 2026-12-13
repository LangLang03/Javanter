package cn.langlang.javanter;

import cn.langlang.javanter.api.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreparedTest {
    private final JavaSession session = new JavaSession();

    @Test
    void reuseRebindsSessionAndInputsWithoutLeakingLocals() {
        var expression = Prepared.expression("x + base");
        var block = Prepared.snippet("int result = x++ + base; return result;");
        var other = new JavaSession().bind("base", 2);
        session.bind("base", 10);
        var inputs = Map.of("x", 5);
        assertEquals(15, session.run(expression, inputs));
        assertEquals(7, other.run(expression, inputs));
        assertEquals(15, session.run(block, inputs).value());
        assertEquals(7, other.run(block, inputs).value());
        assertEquals(6, session.run(block, inputs).variable("x", Integer.class));
        assertEquals(5, inputs.get("x"));
        assertThrows(IllegalArgumentException.class, () -> session.binding("result"));
    }

    @Test
    void reuseAfterAnExceptionDoesNotRetainInputs() {
        var script = Prepared.snippet("return 10 / x;");
        assertThrows(ArithmeticException.class, () -> session.run(script, Map.of("x", 0)));
        assertEquals(5, session.run(script, Map.of("x", 2)).value());
        session.bind("x", 5);
        assertEquals(2, session.run(script).value());
        assertEquals(5, session.run(Prepared.expression("x")));
    }

    @Test
    void typedInputsConvertOnEveryWriteAndCheckReferences() {
        var result = session.snippet("n = 2; n *= 2000000000; return n;", Map.of("n", Input.typed(long.class, 1)));
        assertEquals(4000000000L, result.value());
        assertEquals(result.value(), result.variable("n", Long.class));
        assertThrows(ClassCastException.class, () -> session.snippet("s = 42;", Map.of("s", Input.typed(String.class, null))));
        assertThrows(IllegalArgumentException.class, () -> session.snippet("", Map.of("n", Input.typed(int.class, null))));
        assertThrows(IllegalArgumentException.class, () -> Input.typed(void.class, null));
    }

    @Test
    void constantsRejectWritesInsteadOfRestoringValuesAfterExecution() {
        var inputs = Map.of("n", Input.constant(7));
        session.bind("reached", false);
        for (var write : List.of("n = 0;", "{ n++; }", "n += 1;", "int n = 0;", "var fn = () -> ++n; fn.get();")) {
            assertThrows(IllegalArgumentException.class, () -> session.snippet(write + "reached = true;", inputs));
        }
        assertEquals(false, session.binding("reached"));
        assertThrows(IllegalArgumentException.class, () -> session.snippet("final int x = 1; x++;"));
        assertEquals(7, session.snippet("return n;", inputs).value());
    }

    @Test
    void syntaxErrorsAreSourceLocatedAndLintReturnsThemAsDiagnostics() {
        var source = new Source("Task.java", "int x = 1;\nreturn + ;");
        var syntax = assertThrows(SyntaxException.class, () -> Prepared.snippet(source));
        assertEquals("Task.java", syntax.diagnostic().fileName());
        assertEquals(2, syntax.diagnostic().line());
        assertEquals(10, syntax.diagnostic().column());
        assertEquals(List.of(syntax.diagnostic()), session.lint(source).errors());
        for (var text : List.of("/*", "`", "0x", "\"bad", "'", "\"\\")) {
            var failure = assertThrows(SyntaxException.class, () -> Prepared.expression(new Source("A.java", "\n  " + text)));
            assertTrue(failure.getMessage().startsWith("A.java:2:3:"), failure.getMessage());
        }
        assertEquals("", session.eval("\"\""));
    }
}
