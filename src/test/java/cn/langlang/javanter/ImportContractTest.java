package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ImportContractTest {
    private final JavaSession session = new JavaSession();

    @Test
    void wildcardLookupUsesTheSourceAndDefersAmbiguityUntilUse() {
        String imports = "import java.sql.*; import java.util.*; ";
        assertEquals(1, session.snippet(imports + "return 1;").value());
        assertThrows(IllegalArgumentException.class, () -> session.snippet(imports + "return Date.class;"));
        assertEquals(java.sql.Date.class, session.snippet(imports + "import java.sql.Date; return Date.class;").value());
        assertEquals(java.sql.Date.class, session.snippet("import java.sql.*; return new Date(0L).getClass();").value());
        assertEquals(java.util.Date.class, session.eval("Date.class"));
        assertThrows(IllegalArgumentException.class,
                () -> session.snippet("import java.sql.Date; import java.util.Date; return Date.class;"));
    }

    @Test
    void explicitScriptImportSelectsTheQualifiedClassEvenAfterSimpleNameReuse() {
        session.load("package one; public class Item { public static int id() { return 1; } }");
        session.load("package two; public class Item { public static int id() { return 2; } }");
        assertEquals(1, session.snippet("import one.Item; return Item.id();").value());
        assertEquals(2, session.eval("Item.id()"));
    }

    @Test
    void missingClassMemberCannotFallBackToAnUnrelatedVariable() {
        session.bind("missing", 1).load("class Empty {}");
        assertThrows(RuntimeException.class, () -> session.eval("Empty.missing"));
    }

    public static class Fields { public static int count; }

    @Test
    void staticImportReadsTheLiveHostValue() {
        session.load("import static " + Fields.class.getName() + ".count; class Counter { static int get() { return count; } }");
        Fields.count = 42;
        assertEquals(42, session.callStatic("Counter", "get"));
        Fields.count = 0;
        assertEquals(0, session.callStatic("Counter", "get"));
    }

    @Test
    void nestedAnnotationsResolveInTheirDeclaringSource() {
        session.load("""
                import java.sql.Date;
                @interface Inner { Class value(); }
                @interface Outer { Inner value(); }
                @Outer(@Inner(Date.class)) class Tagged {}
                """);
        assertEquals(java.sql.Date.class, session.eval("""
                Tagged.class.getAnnotation(Outer.class).getValue("value").getValue("value")
                """));
    }
}
