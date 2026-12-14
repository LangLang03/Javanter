package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.api.Input;
import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.api.Prepared;
import cn.langlang.javanter.ast.statement.ForStatement;
import cn.langlang.javanter.parser.Parser;
import cn.langlang.javanter.runtime.environment.Environment;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IntegralLoopTest {
    private final JavaSession session = new JavaSession();

    private static boolean specialize(Environment scope, String source) {
        var loop = (ForStatement) Parser.of(source).parseSnippet().statements().get(0);
        return IntegralLoop.tryRun(scope, loop.getCondition(), loop.getBody(), loop.getUpdates());
    }

    @Test
    void bindsTheRemainingIterationsWithoutRestartingTheLoop() {
        var scope = new Environment().push();
        scope.defineVariable("i", 500, "int");
        scope.defineVariable("sum", 124750, "long");
        scope.defineVariable("end", 100000);
        assertTrue(specialize(scope, "for (; i <= end; i++) { sum += i; }"));
        assertEquals(5000050000L, scope.getVariable("sum"));
        assertEquals(100001, scope.getVariable("i"));
    }

    @Test
    void decliningSpecializationNeverReadsDynamicBindingsOrRunsPartialUpdates() {
        var globals = new Environment();
        globals.defineVariable("global", 10, "int");
        var scope = globals.push();
        scope.defineVariable("i", 0, "int");
        scope.defineVariable("sum", 0, "long");
        scope.defineReader("limit", () -> fail("reader invoked while binding"));
        assertFalse(specialize(scope, "for (; i < limit; i++) sum += i;"));
        assertFalse(specialize(scope, "for (; i < limit.length; i++) sum += limit[i];"));
        assertFalse(specialize(scope, "for (; i < 5; i++) limit.count++;"));
        assertFalse(specialize(scope, "for (; i < global; i++) sum += i;"));
        assertFalse(specialize(scope, "for (; i++ < 5; callback()) sum += i;"));
        assertFalse(specialize(scope.capture().push(), "for (; i < 5; i++) sum += i;"));
        assertEquals(0, scope.getVariable("i"));
        assertEquals(0L, scope.getVariable("sum"));
    }

    @Test
    void arrayIndicesRunOnceAndStoresRespectAliasesAndWidths() {
        var scope = new Environment().push();
        var ints = new int[]{Integer.MAX_VALUE, 7, 8};
        var longs = new long[3];
        scope.defineVariable("ints", ints);
        scope.defineVariable("alias", ints);
        scope.defineVariable("longs", longs);
        scope.defineVariable("i", 0, "int");
        assertTrue(specialize(scope, """
                for (; i < ints.length; ) {
                    ints[i++] += (alias[i - 1] = 1);
                    longs[i - 1] = alias[i - 1]++ + 4000000000L;
                    longs[i - 1] += ++ints[i - 1];
                }
                """));
        assertEquals(3, scope.getVariable("i"));
        assertArrayEquals(new int[]{Integer.MIN_VALUE + 2, 10, 11}, ints);
        assertArrayEquals(new long[]{-294967294L, 4000000018L, 4000000020L}, longs);
    }

    @Test
    void arrayBoundsFailuresCommitExactlyTheSideEffectsBeforeTheFault() {
        for (String op : new String[]{"=", "+="}) {
            var scope = new Environment().push();
            scope.defineVariable("i", 0, "int");
            scope.defineVariable("n", 0, "int");
            var array = new int[2];
            scope.defineVariable("a", array);
            assertThrows(ArrayIndexOutOfBoundsException.class,
                    () -> specialize(scope, "for (; i < 5; ) a[i++] " + op + " ++n;"));
            assertArrayEquals(new int[]{1, 2}, array);
            assertEquals(3, scope.getVariable("i"));
            assertEquals(op.equals("=") ? 3 : 2, scope.getVariable("n"));
        }
    }

    @Test
    void arrayLoopsRebindOnEachRunAndDeclineUnstableReferences() {
        var script = Prepared.snippet("""
                long sum = 0;
                for (int i = 0; i < a.length; i++) { a[i] = i + 4000000000L; sum += a[i]; }
                return sum;
                """);
        assertEquals(4000000499500L, session.run(script, Map.of("a", new long[1000])).value());
        assertEquals(-294966796500L, session.run(script, Map.of("a", new int[1000])).value());
        var result = session.snippet("""
                int[] a = new int[600]; int[] b = a;
                for (int i = 0; i < a.length; i++) {
                    if (i == 500) a = new int[600];
                    a[i] = i;
                }
                return b[499] + b[500] + a[500];
                """);
        assertEquals(999, result.value());
    }

    @Test
    void forEachLoadsLaterElementsAfterMutationsAndKeepsItsOwnVariable() {
        var values = new long[600];
        values[0] = 4_000_000_000L;
        assertEquals(4_000_000_010L, session.snippet("""
                long sum = 0; int v = 3;
                for (var v : values) { sum += v; v++; values[599] = 7; }
                return sum + v;
                """, Map.of("values", values)).value());
        assertEquals(4_000_000_000L, values[0]);
        assertEquals(7L, values[599]);
        assertEquals(600L, session.snippet("""
                long sum = 0;
                for (long x : values) { sum += ++x; }
                return sum;
                """, Map.of("values", new int[600])).value());
    }

    @Test
    void instanceFieldUpdatesUseLiveStorageIncludingThisAndImplicitReceivers() {
        session.load("""
                class Counter {
                    long total;
                    void add() { for (int i = 0; i < 1000; ++i) { this.total += i; total++; } }
                }
                """);
        var counter = session.construct("Counter");
        var scope = new Environment().push();
        scope.defineVariable("a", counter);
        scope.defineVariable("b", counter);
        scope.defineVariable("i", 0, "int");
        assertTrue(specialize(scope, "for (; i < 10; i++) { a.total += i; b.total++; }"));
        assertEquals(55L, counter.getField("total"));
        counter.invokeMethod("add");
        assertEquals(500555L, counter.getField("total"));
    }

    @Test
    void privateFieldChecksAndNullReceiversStayOnTheTakenBranch() {
        session.load("class Counter { private int total; }");
        var script = Prepared.snippet("""
                Counter c = new Counter();
                for (int i = 0; i < end; i++) if (i == 500) c.total++;
                return 42;
                """);
        assertEquals(42, session.run(script, Map.of("end", 500)).value());
        assertThrows(IllegalArgumentException.class, () -> session.run(script, Map.of("end", 501)));
        assertThrows(NullPointerException.class, () -> session.snippet("""
                Counter c = null;
                for (int i = 0; i < 600; i++) if (i == 500) c.total++;
                """));
    }

    @Test
    void preparedLoopsRebindLimitsAndPreserveShadowingAndBoxedWidths() {
        var script = Prepared.snippet("""
                int i = 19; var sum = 0L;
                for (var i = 0; i <= end; ++i) sum = sum + i;
                return sum;
                """);
        for (int end : new int[]{0, 255, 256, 257, 100000, 1001}) {
            var result = session.run(script, Map.of("end", end));
            assertEquals((long) end * (end + 1) / 2, result.value());
            assertEquals(19, result.variables().get("i"));
        }
    }

    @Test
    void evaluatesConditionsAssignmentsAndUpdatesInOrder() {
        var result = session.snippet("""
                int i = 0; long sum = 0; var n = 0;
                while (i++ < 1000) sum += i;
                do { n += i--; } while (i > 0);
                for (; i != 1000; i++, sum += i) { n += (n = i); }
                """);
        assertEquals(1000, result.variables().get("i"));
        assertEquals(1001000L, result.variables().get("sum"));
        assertEquals(1001001, result.variables().get("n"));
    }

    @Test
    void narrowsIntermediateIntsBeforePromotionAndOnEveryStore() {
        var result = session.snippet("""
                long sum = 0; int n = 0; long bits = 7;
                for (long i = 1000; i >= 1; --i) {
                    n += 2000000000L;
                    sum += n * 5;
                    if ((i & 1) == 0) bits ^= n; else bits |= i;
                    if (i % 3 == 1) bits -= i;
                }
                """);
        long sum = 0; int n = 0; long bits = 7;
        for (long i = 1000; i >= 1; --i) {
            n += 2000000000L;
            sum += n * 5;
            if ((i & 1) == 0) bits ^= n; else bits |= i;
            if (i % 3 == 1) bits -= i;
        }
        assertEquals(Map.of("n", n, "sum", sum, "bits", bits), result.variables());
    }

    @Test
    void commitsEarlierSideEffectsWhenArithmeticFails() {
        var result = session.snippet("""
                int i = 0; long sum = 0; int last = 0;
                try {
                    for (; i < 1000; ++i) {
                        sum += i;
                        last = 100 / (500 - i);
                    }
                } catch (ArithmeticException ex) { return sum; }
                """);
        assertEquals(125250L, result.value());
        assertEquals(500, result.variables().get("i"));
        assertEquals(100, result.variables().get("last"));
    }

    @Test
    void fallsBackForChangingTypesCustomStoresAndControlTransfers() {
        var result = session.snippet("""
                var x = 0; long total = 0;
                for (int i = 0; i < 600; i++) if (i == 500) x += 1L;
                for (int i = 0; i < 600; i++) b++;
                outer: for (int i = 0; i < 600; ++i) {
                    if (i == 500) continue outer;
                    if (i == 501) break outer;
                    total += i;
                }
                """, Map.of("b", Input.typed(byte.class, 0)));
        assertEquals(1L, result.variables().get("x"));
        assertEquals((byte) 600, result.variables().get("b"));
        assertEquals(124750L, result.variables().get("total"));
        assertThrows(IllegalArgumentException.class, () -> session.snippet("""
                final int n = 5;
                for (int i = 0; i < 1000; ++i) if (i == 500) n++;
                """));
    }
}
