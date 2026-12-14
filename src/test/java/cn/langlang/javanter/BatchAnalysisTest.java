package cn.langlang.javanter;

import cn.langlang.javanter.analyzer.Diagnostic;
import cn.langlang.javanter.api.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static cn.langlang.javanter.analyzer.Diagnostic.Code.*;
import static org.junit.jupiter.api.Assertions.*;

class BatchAnalysisTest {
    private final JavaSession session = new JavaSession();

    @Test
    void forwardReferencesUseTheDeclaringFilesImportsAndPreserveMainOrder() {
        var app = new Source("App.java", """
                package app;
                import lib.Middle;
                class App extends Middle {
                    static int main(String[] args) { return number() + Helper.extra(); }
                }
                """);
        var middle = new Source("Middle.java", "package lib; import base.*; public class Middle extends Base {}");
        var base = new Source("Base.java", """
                package base;
                public class Base {
                    public static int number() { return 40; }
                    public static int main(String[] args) { return -1; }
                }
                """);
        var helper = new Source("Helper.java", "package app; class Helper { static int extra() { return 2; } }");
        var sources = List.of(app, middle, base, helper);
        assertEquals(List.of(), session.lint(sources).errors());
        assertEquals(List.of(), session.lint(List.of(helper, base, middle, app)).errors());
        assertThrows(IllegalArgumentException.class, () -> session.type("App"));
        assertTrue(session.lint(app).hasErrors());
        var program = session.load(sources);
        assertEquals("app.App", program.entryPoint().orElseThrow());
        assertEquals(42, program.run());
    }

    @Test
    void sameSimpleNamesAndMutualImportsStayLexicalEvenWhenFileNamesRepeat() {
        var files = List.of(
                Source.of("package a; import b.Item; public class A { public static int run() { return Item.b(); } }"),
                Source.of("package b; import a.A; public class Item { public static int b() { return 2; } A a; }"),
                Source.of("package c; public class Item { public static int c() { return 3; } }"),
                Source.of("package c; class C { static int run() { return Item.c() + b.Item.b(); } }"));
        assertEquals(List.of(), session.lint(files).errors());
        session.load(files);
        assertEquals(2, session.callStatic("a.A", "run"));
        assertEquals(5, session.callStatic("c.C", "run"));
    }

    @Test
    void badFilesDoNotPreventAnalysisOfOtherFiles() {
        var report = session.lint(List.of(new Source("Lex.java", "int x = #;"),
                new Source("Parse.java", "int x = ;"),
                new Source("Use.java", "class Use { static void run() {\n    Helper.typo(12);\n} }"),
                new Source("Helper.java", "class Helper {}"),
                new Source("Duplicate.java", "class Helper {}")));
        assertEquals(List.of(LEXICAL, SYNTAX, UNKNOWN_METHOD, DUPLICATE_TYPE),
                report.errors().stream().map(Diagnostic::code).toList());
        var error = report.errors().get(2);
        assertEquals("Use.java", error.fileName());
        assertEquals("Use", error.className());
        assertEquals("run", error.methodName());
        assertEquals(2, error.line());
        assertEquals(12, error.column());
        assertEquals("SYM003", error.code().id());
        assertEquals("Duplicate.java", report.errors().get(3).fileName());
    }

    @Test
    void allStaticFailuresPrecedeFirstSideEffect() {
        session.bind("count", 0);
        for (String invalid : List.of("return unknown;", "missing();", "System.out.printlX(1);",
                "System.missing.println(1);", "int n = \"oops\";", "NoSuchType value;", "1 = 2;",
                "int n = 1; n = \"bad\";", "List<Unknown> value;", "{ int hidden = 1; } return hidden;")) {
            var source = new Source("Test.java", "count++;\n" + invalid);
            var failure = assertThrows(AnalysisException.class, () -> session.execute(source), invalid);
            assertEquals(session.lint(source).errors(), failure.analysis().errors());
            assertEquals(2, failure.analysis().errors().get(0).line());
            assertEquals(0, session.binding("count"));
        }
        assertThrows(SyntaxException.class, () -> session.execute("count++;\nint n = ;"));
        assertThrows(SyntaxException.class, () -> session.execute("count++; var n;"));
        assertThrows(AnalysisException.class, () -> session.execute("""
                class App { static void main(String[] a) { count++; Helper.nope(); } }
                class Helper {}
                """));
        var misplaced = assertThrows(AnalysisException.class, () -> session.execute("""
                class Bad { Bad() { count++; this(1); } Bad(int n) {} static void main(String[] a) { new Bad(); } }
                """));
        assertEquals(CONSTRUCTOR_POSITION, misplaced.analysis().errors().get(0).code());
        assertThrows(AnalysisException.class, () -> session.eval("++count + missing"));
        assertEquals(0, session.binding("count"));
        assertThrows(ArithmeticException.class, () -> session.execute("count++; int n = 1 / 0;"));
        assertEquals(1, session.binding("count"));
    }

    @Test
    void evenEnumConstructorsWaitForValidationOfAllInputs() {
        var events = new java.util.ArrayList<>();
        session.bind("events", events);
        var first = Source.of("enum Early { ONE; Early() { events.add(1); } }");
        var broken = Source.of("class Broken { int n = ; }");
        assertThrows(SyntaxException.class, () -> session.load(List.of(first, broken)));
        var missing = Source.of("class Later { static class Inner { int n = missing; } }");
        assertThrows(AnalysisException.class, () -> session.load(List.of(first, missing)));
        assertEquals(List.of(), session.lint(first).errors());
        assertTrue(events.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> session.type("Early"));
        session.load(first);
        assertEquals(List.of(1), events);
    }

    @Test
    void preparedValidationUsesCurrentInputsAndSessionWithoutExecutingCallbacks() {
        session.bind("count", 0).function("plus", values -> 1 + (int) values.get(0));
        session.load("class Helper { public static int value = 40; }");
        var snippet = Prepared.snippet(new Source("rule.java", "count++; return plus(Helper.value) + n;"));
        var error = assertThrows(AnalysisException.class, () -> session.run(snippet));
        assertEquals("rule.java", error.analysis().errors().get(0).fileName());
        assertEquals(0, session.binding("count"));
        assertEquals(42, session.run(snippet, Map.of("n", 1)).value());
        assertThrows(AnalysisException.class, () -> new JavaSession().run(snippet, Map.of("n", 1)));
        assertEquals(List.of(), session.lint("return plus(count) + Helper.value + args.length;").errors());
    }

    @Test
    void checkScopesImportsAndSignaturesWithoutLeakingNames() {
        var report = session.lint(List.of(
                Source.of("import static java.lang.Integer.*; class A { static int v = MAX_VALUE; }"),
                Source.of("class B { static int n = MAX_VALUE; }"),
                Source.of("class C { int n; static void f(int n) { { int hidden = n; } int k = hidden; } }"),
                Source.of("class D { static void f(int n) {} static void g() { f(); } }"),
                Source.of("class E { static int n = A.missing; }"),
                Source.of("class F { static int n = C.n; }"),
                Source.of("import nope.Missing; class G {}"),
                Source.of("import java.sql.Date; import java.util.Date; class H {}")));
        assertEquals(List.of(UNKNOWN_SYMBOL, UNKNOWN_SYMBOL, ARGUMENT_COUNT, UNKNOWN_FIELD, STATIC_CONTEXT,
                UNKNOWN_IMPORT, CONFLICTING_IMPORT), report.errors().stream().map(Diagnostic::code).toList());
        assertEquals(List.of(), session.lint("""
                class A { static void f(int... n) {} static void g() { f(); f(1,2); } }
                """).errors());
    }

    @Test
    void warningsDoNotBlockLinkingOrExecution() {
        var source = Source.of("sealed class Shape { static int main(String[] args) { return 42; } }");
        assertEquals(MISSING_PERMITS, session.lint(source).warnings().get(0).code());
        assertEquals(42, session.execute(source));
    }

    @Test
    void forwardNestedImportAndEnumArgumentsCanUseLaterDeclarations() {
        var files = List.of(Source.of("""
                import lib.Outer.Inner;
                enum Early { ONE(Inner.number()); Early(int n) { events.add(n); } }
                """), Source.of("""
                package lib; public class Outer {
                    public static class Inner { public static int number() { return 42; } }
                }
                """));
        var events = new java.util.ArrayList<>();
        session.bind("events", events);
        assertEquals(List.of(), session.lint(files).errors());
        assertTrue(events.isEmpty());
        session.load(files);
        assertEquals(List.of(42), events);
    }

    @Test
    void enumCasesUseTheSelectorEvenInADifferentSource() {
        var files = List.of(Source.of("""
                class Run {
                    static int main(String[] args) {
                        Color c = Color.RED;
                        return switch (c) { case RED -> 42; default -> 0; };
                    }
                }
                """), Source.of("enum Color { RED, GREEN }"));
        assertEquals(42, session.load(files).run());
        assertEquals(42, session.snippet("Color c = Color.RED; return switch(c){case RED -> 42; default -> 0;};").value());
        assertEquals(UNKNOWN_SYMBOL, session.lint("return RED;").errors().get(0).code());
    }

    @Test
    void diagnosticsKeepInputOrderAndIncludeIndependentSnippetFailures() {
        var report = session.lint(List.of(Source.of("int local = 1; return typo;"), Source.of("int x = ;"),
                Source.of("return local;"), Source.of("import java.sql.*; import java.util.*; return Date.class;")));
        assertEquals(List.of(UNKNOWN_SYMBOL, SYNTAX, UNKNOWN_SYMBOL, CONFLICTING_IMPORT),
                report.errors().stream().map(Diagnostic::code).toList());
    }

    @Test
    void scriptStaticImportsAreLexicalLazyAndLive() {
        var events = new java.util.ArrayList<>();
        session.bind("events", events);
        var entry = Source.of("""
                import static lib.Util.next;
                import static lib.Util.value;
                class App { static int main(String[] args) { return next() + value; } }
                """);
        var util = Source.of("""
                package lib;
                public class Util {
                    static { events.add(1); }
                    public static int value = 20;
                    public static int next() { return ++value; }
                }
                """);
        assertEquals(List.of(), session.lint(List.of(entry, util)).errors());
        assertEquals(UNKNOWN_IMPORT, session.lint(List.of(util,
                Source.of("import static lib.Util.typo; class Missing {}"))).errors().get(0).code());
        var app = session.load(List.of(entry, util));
        assertTrue(events.isEmpty());
        assertEquals(42, app.run());
        assertEquals(List.of(1), events);
        assertEquals(44, session.snippet("import static lib.Util.*; return next() + value;").value());
        assertEquals(UNKNOWN_METHOD, session.lint("return next();").errors().get(0).code());
    }

    @Test
    void checkKnownInstanceMembersAcrossFilesBeforeExecution() {
        var files = List.of(Source.of("""
                class App {
                    static void main(String[] args) {
                        count++;
                        Helper h = new Helper();
                        h.valid();
                        h.missing();
                        int n = new Helper().typo;
                    }
                }
                """), Source.of("class Helper { void valid() {} }"));
        session.bind("count", 0);
        var report = session.lint(files);
        assertEquals(List.of(UNKNOWN_METHOD, UNKNOWN_FIELD), report.errors().stream().map(Diagnostic::code).toList());
        var error = assertThrows(AnalysisException.class, () -> session.load(files).run());
        assertEquals(report, error.analysis());
        assertEquals(0, session.binding("count"));
    }
}
