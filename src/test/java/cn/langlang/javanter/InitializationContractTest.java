package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InitializationContractTest {
    private final JavaSession session = new JavaSession();

    @Test
    void fieldsAndBlocksOnTheSameLineFollowTextualOrder() {
        session.load("class Box { int n = 2; { n *= 3; } int result = n; { n += 1; } int last = n; }");
        var box = session.construct("Box");
        assertEquals(6, box.getField("result"));
        assertEquals(7, box.getField("last"));
    }

    @Test
    void defaultsExistBeforeSuperclassConstructionAndAreNeverReapplied() {
        session.load("""
                class Parent { Parent() { init(); } void init() {} }
                class Child extends Parent {
                    int n; int[] array; static long[] values;
                    void init() { n = n + 7; }
                }
                """);
        var child = session.construct("Child");
        assertEquals(7, child.getField("n"));
        assertNull(child.getField("array"));
        assertNull(session.eval("Child.values"));
    }

    @Test
    void initializationFailureIsRememberedWithItsCause() {
        session.load("class Bad { static { throw new IllegalStateException(\"init\"); } static int x; }");
        var first = assertThrows(InterpreterException.class, () -> session.eval("Bad.x"));
        var next = assertThrows(NoClassDefFoundError.class, () -> session.eval("Bad.x"));
        assertSame(first, next.getCause());
    }

    @Test
    void parameterizedViewsObserveTheSameStaticStorage() {
        session.load("class Box<T> { static int n = 2; }");
        var view = session.type("Box").withTypeBindings(Map.of());
        assertEquals(2, session.eval("Box.n"));
        assertEquals(2, view.staticValue("n"));
        view.putStaticFieldValue("n", 3);
        assertEquals(3, session.eval("Box.n"));
    }
}
