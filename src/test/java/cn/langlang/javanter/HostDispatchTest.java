package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import java.util.List;
import java.util.function.IntUnaryOperator;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostDispatchTest {
    public static class Overloads {
        final String selected;
        public Overloads(int n) { selected = "int"; }
        public Overloads(double n) { selected = "double"; }
        public Overloads(IntUnaryOperator op) { selected = "callback:" + op.applyAsInt(2); }
        public static String pick(long value) { return "long"; }
        public static String pick(double value) { return "double"; }
        public static String pick(String value) { return "String"; }
        public static String pick(Object value) { return "Object"; }
        public static String pick(int... values) { return "int[]"; }
        public static String collision(Object value) { return "static"; }
        public String collision(String value) { return "instance"; }
        public static Object first(Object... values) { return values[0]; }
        public static char character(char c) { return c; }
    }

    private final JavaSession session = new JavaSession().bind("Host", Overloads.class);

    @Test
    void repeatedDispatchChecksBothArgumentsArityAndValueDependentConversions() {
        for (int i = 0; i < 3; i++) {
            assertEquals(2, session.eval("Math.max(1, 2)"));
            assertEquals(3L, session.eval("Math.max(1, 3L)"));
            assertEquals(4.0, session.eval("Math.max(4.0, 3L)"));
            assertEquals("int[]", session.eval("Host.pick()"));
            assertEquals("long", session.eval("Host.pick(2)"));
            assertEquals("int[]", session.eval("Host.pick(2, 3)"));
            assertEquals("String", session.eval("Host.pick(null)"));
            assertEquals('a', session.eval("Host.character(\"a\")"));
            assertThrows(RuntimeException.class, () -> session.eval("Host.character(\"ab\")"));
            assertEquals("static", session.eval("Host.collision(\"abc\")"));
            assertEquals("instance", session.eval("new Host(1).collision(\"abc\")"));
        }
    }

    @Test
    void numericWideningAndExactTypesBeatPackingAndObjectFallback() {
        assertEquals("long", session.eval("Host.pick(1)"));
        assertEquals("double", session.eval("Host.pick(1.5)"));
        assertEquals("String", session.eval("Host.pick(null)"));
        assertEquals("int[]", session.eval("Host.pick(1,2,3)"));
        assertEquals("int[]", session.eval("Host.pick(new int[]{1,2})"));
        assertInstanceOf(Long.class, session.eval("Math.max(2, 4L)"));
        assertInstanceOf(Integer.class, session.snippet("var f = Math::abs; return f.apply(-3);").value());
    }

    @Test
    void constructorReferencesAndNewUseTheSameOverloadsAndConverters() {
        assertEquals("int", ((Overloads) session.eval("new Host(1)")).selected);
        assertEquals("double", ((Overloads) session.snippet("var f = Host::new; return f.apply(1.2);").value()).selected);
        assertEquals("callback:3", ((Overloads) session.eval("new Host(x -> x + 1)")).selected);
    }

    @Test
    void receiverKindIsFilteredBeforeScoring() {
        assertEquals("static", session.eval("Host.collision(\"a\")"));
        assertEquals("instance", session.eval("new Host(1).collision(\"a\")"));
        assertEquals("static", session.snippet("var f = Host::collision; return f.apply(\"a\");").value());
    }

    @Test
    void varargsDoNotFlattenAListOrPrimitiveArrayPassedAsObject() {
        for (var value : List.of(List.of(1, 2), new int[]{1, 2})) {
            session.bind("items", value);
            assertSame(value, session.eval("Host.first(items)"));
        }
    }
}
