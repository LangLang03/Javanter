package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DispatchContractTest {
    private final JavaSession session = new JavaSession();

    @Test
    void implicitCallsKeepVirtualDispatchAndOverloadsInArrayLoops() {
        session.load("""
                class Base {
                    int next(int i) { return i + 1; }
                    long next(long i) { return i + 3; }
                    long run() {
                        int[] a = new int[600];
                        long sum = 0;
                        for (int i = 0; i < a.length; i++) { a[i] = next(i); sum += a[i]; }
                        return sum + next(0L);
                    }
                }
                class Child extends Base { int next(int i) { return i + 2; } }
                """);
        assertEquals(180303L, session.eval("new Base().run()"));
        assertEquals(180903L, session.eval("new Child().run()"));
    }

    @Test
    void directReturnsPreserveNullParametersFinallyAndExceptionFrames() {
        session.load("""
                class Calls {
                    static int visits;
                    static Object identity(Object x) { return x; }
                    static int nested() { try { return 4; } finally { visits++; } }
                    static int broken(int x) { return 1 / x; }
                    static int outer() { return broken(0); }
                }
                """);
        assertNull(session.eval("Calls.identity(null)"));
        assertEquals(4, session.eval("Calls.nested()"));
        assertEquals(1, session.eval("Calls.visits"));
        var error = assertThrows(InterpreterException.class, () -> session.eval("Calls.outer()"));
        assertInstanceOf(ArithmeticException.class, error.getCause());
        assertEquals(List.of("broken", "outer"), error.getInterpreterStackTrace().stream()
                .map(frame -> frame.getMethodName()).toList());
    }

    @Test
    void boundReferenceEvaluatesOnceAndRetainsOriginalReceiver() {
        session.load("""
                class Box {
                    static int visits;
                    int n;
                    Box(int n) { this.n = n; }
                    Box self() { visits++; return this; }
                    int read() { return n; }
                }
                """);
        var result = session.snippet("""
                Box box = new Box(3);
                var fn = box.self()::read;
                int before = Box.visits;
                box = new Box(8);
                return fn.get() + fn.get();
                """);
        assertEquals(1, result.variable("before", Integer.class));
        assertEquals(6, result.value());
        assertEquals(1, session.eval("Box.visits"));
        assertThrows(NullPointerException.class, () -> session.snippet("Box x = null; var f = x::read;"));
    }

    @Test
    void hostCallbackAndDirectCallKeepTheSameBoundReceiver() {
        session.bind("numbers", List.of(2, 4));
        assertEquals(List.of(5, 7), session.snippet("""
                String s = "abc";
                var addLength = s::length;
                s = "x";
                return numbers.stream().map(n -> n + addLength.get()).toList();
                """).value());
        assertEquals(3, session.snippet("""
                String s = "abc";
                var f = s::length;
                s = "x";
                return java.util.Optional.empty().orElseGet(f);
                """).value());
    }

    @Test
    void unboundReferenceUsesVirtualDispatchAndConstructorReferenceUsesActualArrayType() {
        session.load("class Base { int read() { return 1; } } class Sub extends Base { int read() { return 2; } }");
        assertEquals(2, session.snippet("var f = Base::read; return f.apply(new Sub());").value());
        assertArrayEquals(new int[3], (int[]) session.snippet("var f = int[]::new; return f.apply(3);").value());
        var matrix = (String[][]) session.snippet("var f = String[][]::new; return f.apply(2);").value();
        assertEquals(2, matrix.length);
        assertNull(matrix[0]);
    }

    @Test
    void accessIsCheckedInTheDeclaringNestEvenWhenInvokedElsewhere() {
        session.load("""
                class Owner {
                    private int hidden() { return 42; }
                    static class Nested { static Object ref(Owner o) { return o::hidden; } }
                }
                """);
        assertEquals(42, session.snippet("var f = Owner.Nested.ref(new Owner()); return f.get();").value());
        assertThrows(IllegalArgumentException.class, () -> session.snippet("var f = new Owner()::hidden; f.get();"));
    }

    @Test
    void nullReceiverCannotBeResolvedAgainAsATypeAfterArgumentsHaveRun() {
        session.bind("count", 0);
        assertThrows(NullPointerException.class, () -> session.snippet("Object Math = null; Math.abs(++count);"));
        assertEquals(1, session.binding("count"));
    }

    @Test
    void invalidJumpsCannotLeaveTheMethodOrLambdaBody() {
        session.load("class Bad { static int broken() { yield 1; } }");
        var error = assertThrows(InterpreterException.class, () -> session.callStatic("Bad", "broken"));
        assertTrue(error.getMessage().contains("yield"));
        var invalid = assertThrows(InterpreterException.class, () -> session.snippet(
                "var f = () -> { break; }; for (int i=0; i<1; i++) f.run();"));
        assertTrue(invalid.getMessage().contains("break"));
    }
}
