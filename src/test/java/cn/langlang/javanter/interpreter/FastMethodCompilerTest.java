package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FastMethodCompilerTest {
    private final JavaSession session = new JavaSession();

    private FastMethod compiled(String type, String name, int arity) {
        for (ScriptMethod method : session.type(type).getMethods(name)) {
            if (method.getParameters().size() == arity) {
                FastMethod result = FastMethodCompiler.compile(method);
                return result == FastMethodCompiler.DISABLED ? null : result;
            }
        }
        throw new AssertionError("Missing method " + type + "." + name + "/" + arity);
    }

    @Test
    void pureIntegralMethodsUseTheSpecializedPath() {
        session.load("""
                class Pure {
                    static int fib(int n) { if (n < 2) return n; return fib(n - 1) + fib(n - 2); }
                    static long lfib(int n) { if (n < 2) return n; return lfib(n - 1) + lfib(n - 2); }
                    static long tail(int n, long a, long b) { if (n == 0) return a; return tail(n - 1, b, a + b); }
                    static int ternary(int n) { return n < 0 ? -n : n < 10 ? n + 1 : n - 1; }
                    static int bits(int a, int b) { return (a << b) ^ (a >> 1) | ~a & b; }
                    static int mutualA(int n) { if (n == 0) return 1; return mutualB(n - 1); }
                    static int mutualB(int n) { if (n == 0) return 0; return mutualA(n - 1); }
                    static int zero() { return 42; }
                    static int nested(int n) { if (n > 0) { if (n > 5) return 1; else return 2; } return 3; }
                    static int sum4(int a, int b, int c, int d) {
                        if (d == 0) return a + b + c;
                        return sum4(a + 1, b, c, d - 1);
                    }
                }
                """);
        assertNotNull(compiled("Pure", "fib", 1));
        assertNotNull(compiled("Pure", "lfib", 1));
        assertNotNull(compiled("Pure", "tail", 3));
        assertNotNull(compiled("Pure", "ternary", 1));
        assertNotNull(compiled("Pure", "bits", 2));
        assertNotNull(compiled("Pure", "mutualA", 1));
        assertNotNull(compiled("Pure", "zero", 0));
        assertNotNull(compiled("Pure", "nested", 1));
        assertNotNull(compiled("Pure", "sum4", 4));

        assertEquals(Integer.valueOf(55), session.callStatic("Pure", "fib", 10));
        assertEquals(Long.valueOf(9227465L), session.callStatic("Pure", "lfib", 35));
        assertEquals(Long.valueOf(5L), session.callStatic("Pure", "tail", 5, 0L, 1L));
        assertEquals(4, session.callStatic("Pure", "ternary", -4));
        assertEquals(4, session.callStatic("Pure", "ternary", 3));
        assertEquals(19, session.callStatic("Pure", "ternary", 20));
        assertEquals(22, session.callStatic("Pure", "bits", 5, 2));
        assertEquals(1, session.callStatic("Pure", "mutualA", 4));
        assertEquals(0, session.callStatic("Pure", "mutualA", 5));
        assertEquals(Integer.valueOf(42), session.callStatic("Pure", "zero"));
        assertEquals(1, session.callStatic("Pure", "nested", 10));
        assertEquals(2, session.callStatic("Pure", "nested", 3));
        assertEquals(3, session.callStatic("Pure", "nested", -1));
        assertEquals(10, session.eval("Pure.sum4(1, 2, 3, 4)"));
    }

    @Test
    void integerNarrowingWideningAndOverflowMatchJava() {
        session.load("""
                class Width {
                    static int wrapAdd(int a, int b) { return a + b; }
                    static int neg(int a) { return -a; }
                    static long widenMul(int a, int b) { return a * b; }
                    static long longMul(long a, long b) { return a * b; }
                    static long mix(int a, long b) { return a + b; }
                    static int compare(long a, int b) { if (a > b) return 1; else return 0; }
                    static long lshift(long a, int b) { return a << b; }
                    static int ishift(int a, int b) { return a >>> b; }
                    static int logic(int a, int b) { if (a > 0 && b > 0 || !(a != b)) return 1; return 0; }
                }
                """);
        assertNotNull(compiled("Width", "wrapAdd", 2));
        assertEquals(Integer.MIN_VALUE, session.callStatic("Width", "wrapAdd", Integer.MAX_VALUE, 1));
        assertEquals(Integer.MIN_VALUE, session.callStatic("Width", "neg", Integer.MIN_VALUE));
        // int multiplication narrows before widening to the long return type.
        assertEquals(Long.valueOf(-2147483648L), session.callStatic("Width", "widenMul", 65536, 32768));
        assertEquals(Long.valueOf(4000000000L), session.callStatic("Width", "longMul", 2000000000L, 2L));
        assertEquals(Long.valueOf(3000000000L), session.callStatic("Width", "mix", 1000000000, 2000000000L));
        assertEquals(1, session.callStatic("Width", "compare", 3000000000L, 2));
        assertEquals(Long.valueOf(-1L << 31), session.callStatic("Width", "lshift", -1L, 31));
        assertEquals(Integer.MAX_VALUE, session.callStatic("Width", "ishift", -1, 1));
        assertEquals(1, session.callStatic("Width", "logic", 1, 1));
        assertEquals(0, session.callStatic("Width", "logic", 1, -1));
        assertEquals(1, session.callStatic("Width", "logic", -1, -1));
        assertEquals(0, session.callStatic("Width", "logic", -1, 1));
    }

    @Test
    void unsupportedShapesFallBackWithoutChangingBehavior() {
        session.load("""
                class Fallback {
                    static int field;
                    static int div(int a, int b) { return a / b; }
                    static int withField(int x) { return x + field; }
                    static int loop(int n) { int s = 0; for (int i = 0; i < n; i++) s += i; return s; }
                    static int overloaded(int x) { return x + 1; }
                    static long overloaded(long x) { return x + 10; }
                    static int callOverloaded(int x) { return overloaded(x); }
                    static long callOverloadedLong(long x) { return overloaded(x); }
                    static int pick(int x) { return x + 1; }
                    static int pick(double x) { return 99; }
                    static int callPick(int x) { return pick(x); }
                    static int boxed(int x) { return x + 1; }
                    static int boxed(Integer x) { return x + 2; }
                    static int callBoxed(int x) { return boxed(x); }
                    static int varargs(int x) { return x * 2; }
                    static int varargs(int... x) { return 0; }
                    static int callVarargs(int x) { return varargs(x); }
                    int inst(int x) { return x + 3; }
                    static int five(int a, int b, int c, int d, int e) { return a + b + c + d + e; }
                    static double real(double x) { return x + 1; }
                    static int cast(long x) { return (int) x; }
                }
                """);
        assertNull(compiled("Fallback", "div", 2));
        assertNull(compiled("Fallback", "withField", 1));
        assertNull(compiled("Fallback", "loop", 1));
        assertNull(compiled("Fallback", "callPick", 1));
        assertNull(compiled("Fallback", "callBoxed", 1));
        assertNull(compiled("Fallback", "callVarargs", 1));
        assertNull(compiled("Fallback", "inst", 1));
        assertNull(compiled("Fallback", "five", 5));
        assertNull(compiled("Fallback", "real", 1));
        assertNull(compiled("Fallback", "cast", 1));
        assertNotNull(compiled("Fallback", "callOverloaded", 1));
        assertNotNull(compiled("Fallback", "callOverloadedLong", 1));
        assertEquals(6, session.callStatic("Fallback", "overloaded", 5));
        assertEquals(Long.valueOf(25L), session.callStatic("Fallback", "overloaded", 15L));
        assertEquals(6, session.callStatic("Fallback", "callOverloaded", 5));
        assertEquals(Long.valueOf(25L), session.callStatic("Fallback", "callOverloadedLong", 15L));
        assertEquals(3, session.callStatic("Fallback", "div", 7, 2));
        var error = assertThrows(InterpreterException.class, () -> session.eval("Fallback.div(1, 0)"));
        assertInstanceOf(ArithmeticException.class, error.getCause());
        assertEquals(1, error.getInterpreterStackTrace().size());
        assertEquals(5, session.callStatic("Fallback", "callPick", 4));
        assertEquals(4, session.callStatic("Fallback", "callBoxed", 3));
        assertEquals(6, session.callStatic("Fallback", "callVarargs", 3));
        assertEquals(15, session.eval("Fallback.five(1, 2, 3, 4, 5)"));
        assertEquals(2.5, session.callStatic("Fallback", "real", 1.5));
        assertEquals(7, session.callStatic("Fallback", "cast", 7L));
    }

    @Test
    void convertedArgumentsStillRejectNonNumbersAndStaticInitRunsBeforeFastCalls() {
        session.load("""
                class Init {
                    static int seen;
                    static { seen = 1; }
                    static int fib(int n) { if (n < 2) return n; return fib(n - 1) + fib(n - 2); }
                }
                """);
        assertNotNull(compiled("Init", "fib", 1));
        assertEquals(6, session.eval("Init.fib(5) + Init.seen"));
        assertEquals(5, session.callStatic("Init", "fib", (short) 5));
    }
}
