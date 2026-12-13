package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EngineContractTest {
    private final JavaSession session = new JavaSession();

    @Test
    void arrayAssignmentComputesIndexOnceAndReadsBeforeRhs() {
        var result = session.snippet("""
                int[] a = {5, 9}; int i = 0;
                a[i++] += (a[0] = 12);
                int before = a[i++]++;
                return a[0] + a[1];
                """);
        assertEquals(27, result.value());
        assertEquals(2, result.variables().get("i"));
        assertEquals(9, result.variables().get("before"));
    }

    @Test
    void fieldAssignmentEvaluatesReceiverOnce() {
        session.load("""
                class Box {
                    static int visits; int n = 2;
                    Box self() { visits++; return this; }
                    int change() { self().n *= 3; return visits * 10 + n; }
                }
                """);
        assertEquals(16, session.construct("Box").invokeMethod("change"));
    }

    @Test
    void constructorCycleFailsWithoutRecursingIntoTheHostStack() {
        session.load("class Loop { Loop() { this(1); } Loop(int x) { this(); } }");
        assertThrows(IllegalArgumentException.class, () -> session.construct("Loop"));
        assertThrows(IllegalArgumentException.class, () -> session.construct("Loop", "wrong type"));
        assertEquals(4, session.eval("2 + 2"));
    }

    @Test
    void reflectionAndDirectAccessShareNestedStaticState() {
        session.load("package pkg; class Outer { static class Inner { public static int x = 8; } }");
        assertEquals(8, session.eval("Outer.Inner.x"));
        session.execute("Outer.Inner.class.getField(\"x\").set(null, 13);");
        assertEquals(13, session.eval("Outer.Inner.x"));
    }

    @Test
    void resourceClosePrecedesCatchAndFinally() {
        var order = new ArrayList<String>();
        session.bind("order", order);
        var result = session.snippet("""
                try (var a = first; var b = second) {
                    order.add("body"); throw new IllegalArgumentException("bad");
                } catch (IllegalArgumentException e) {
                    order.add("catch");
                } finally { order.add("finally"); }
                """, Map.of("first", (AutoCloseable) () -> order.add("first"),
                        "second", (AutoCloseable) () -> order.add("second")));
        assertEquals(List.of("body", "second", "first", "catch", "finally"), order);
        assertFalse(result.variables().containsKey("a"));
    }

    @Test
    void acquisitionFailureClosesEarlierResourcesBeforeCatch() {
        var closed = new ArrayList<String>();
        session.bind("first", (AutoCloseable) () -> closed.add("closed"));
        session.function("fail", args -> { throw new IllegalStateException("init"); });
        session.bind("closed", closed);
        assertEquals(1, session.snippet("""
                try (var a = first; var b = fail()) { return 0; }
                catch (IllegalStateException e) { return closed.size(); }
                """).value());
    }

    @Test
    void closeFailureSupersedesReturnButIsSuppressedByBodyFailure() {
        var closeFailure = new IOException("closing");
        session.bind("broken", (AutoCloseable) () -> { throw closeFailure; });
        assertEquals(2, session.snippet("try (var a = broken) { return 1; } catch (IOException e) { return 2; }").value());
        var failure = assertThrows(InterpreterException.class, () -> session.snippet(
                "try (var a = broken) { throw new IllegalStateException(\"primary\"); }"));
        assertEquals("primary", failure.getCause().getMessage());
        assertArrayEquals(new Throwable[]{closeFailure}, failure.getCause().getSuppressed());
    }

    @Test
    void nestedControlFlowSurvivesCatchAndFinally() {
        assertEquals(4, session.snippet("""
                int n = 0;
                outer: for (int i=0; i<4; i++) {
                    for (int j : new int[]{1,2}) {
                        try { continue outer; } catch (Throwable e) { n += 100; } finally { n++; }
                    }
                }
                return n;
                """).value());
    }

    @Test
    void staticInitializerDoesNotReadCallerLocals() {
        session.bind("seed", 12).load("class Box { static int x = seed; }");
        assertEquals(12, session.snippet("int seed = 8; return Box.x;").value());
    }
}
