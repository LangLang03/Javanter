package cn.langlang.javanter;

import cn.langlang.javanter.analyzer.Analysis;
import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.api.Source;
import cn.langlang.javanter.language.LanguageService;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Generic declarations, substitution, bounds and wildcards. */
class GenericsContractTest {
    private static Analysis lint(String code) {
        return new JavaSession().lint(List.of(new Source("Test.java", code)));
    }
    private static void accepts(String code) {
        var report = lint(code);
        assertTrue(report.errors().isEmpty(), () -> report.errors().toString());
    }
    private static String rejects(String code) {
        var report = lint(code);
        assertFalse(report.errors().isEmpty(), "expected a generic diagnostic");
        return report.errors().get(0).message();
    }
    private static String receiver(String code) {
        int caret = code.indexOf('|');
        String text = code.replace("|", "");
        return new LanguageService().update(Map.of("Test.java", text))
                .receiverType("Test.java", caret).orElse("");
    }

    @Test void acceptsWellTypedGenericCode() {
        accepts("class Box<T>{ T v; void set(T x){v=x;} T get(){return v;} }"
                + "class Test{ void f(){ Box<String> b=new Box<String>(); b.set(\"x\"); String s=b.get(); } }");
        accepts("import java.util.*; class Test{ void f(){ List<String> l=new ArrayList<>(); l.add(\"x\"); } }");
        accepts("import java.util.*; class Test{ void f(){ List<String> l=Collections.emptyList(); } }");
        accepts("import java.util.*; class Test{ void f(){ List<? extends Number> l=new ArrayList<Integer>(); Number n=l.get(0); } }");
        accepts("import java.util.*; class Test{ void f(){ List<? super Integer> l=new ArrayList<Object>(); l.add(1); } }");
        accepts("class Box<T>{ T get(){return null;} } class StringBox extends Box<String>{}"
                + "class Test{ void f(){ StringBox b=new StringBox(); String s=b.get(); } }");
        accepts("class Test{ static <T> T id(T t){return t;} void f(){ String s=id(\"x\"); } }");
        accepts("class N<T extends Number>{ T v; void set(T x){v=x;} }"
                + "class Test{ void f(){ N<Integer> n=new N<Integer>(); n.set(1); } }");
        accepts("class Pair<K,V extends Comparable<K>>{} class Test{ Pair<String,String> p; }");
        accepts("class Box<T>{ T v; void set(T x){v=x;} T get(){return v;} }"
                + "class Test{ void f(){ Box b=new Box(); b.set(\"x\"); String s=(String)b.get(); } }");
        accepts("import java.util.*; class Test{ void f(){ List<List<String>> l=new ArrayList<List<String>>();"
                + " l.add(new ArrayList<String>()); } }");
        accepts("import java.util.*; class Test{ void f(){ List<int[]> l=new ArrayList<int[]>(); l.add(new int[1]); } }");
        accepts("record R<T>(T v){} class Test{ void f(){ R<String> r=new R<String>(\"x\"); String s=r.v(); } }");
        accepts("import java.util.*; class Test{ void f(){ Optional<String> o=Optional.of(\"x\"); String s=o.get(); } }");
        accepts("import java.util.*; import java.util.stream.*;"
                + " class Test{ void f(){ List<String> l=Stream.of(\"a\").collect(Collectors.toList()); } }");
    }

    @Test void rejectsGenericTypeMismatches() {
        assertTrue(rejects("class Box<T>{ void set(T x){} }"
                + "class Test{ void f(){ Box<String> b=new Box<String>(); b.set(42); } }")
                .contains("No applicable overload"));
        assertTrue(rejects("class Box<T>{} class Test{ void f(){ Box<String> b=new Box<Integer>(); } }")
                .contains("Cannot assign"));
        assertTrue(rejects("class N<T extends Number>{} class Test{ N<String> n; }")
                .contains("not within bound"));
        assertTrue(rejects("class Box<T>{} class Test{ Box<String,Integer> b; }")
                .contains("Wrong number of type arguments"));
        assertTrue(rejects("class Test{ String<Integer> s; }").contains("not a generic type"));
        assertTrue(rejects("class Box<T>{} class Test{ Box<int> b; }").contains("Primitive type arguments"));
        assertTrue(rejects("class N<T extends Number>{} class Test{ N<?> n; }").contains("Wildcard type argument"));
        assertTrue(rejects("class Pair<K,V extends Comparable<K>>{} class Test{ Pair<String,Integer> p; }")
                .contains("Comparable<String>"));
        assertTrue(rejects("class A<T>{} class B extends A<String,Integer>{}")
                .contains("Wrong number of type arguments"));
        assertTrue(rejects("class A<T extends Number>{} class B extends A<String>{}")
                .contains("not within bound"));
    }

    @Test void acceptsGenericInheritance() {
        accepts("class A<T>{} class B extends A<String>{}");
        accepts("interface I<T>{} class C implements I<String>{}");
        accepts("import java.util.*; class Test{ void f(){ List<String> l=new ArrayList<String>(); l.add(\"x\");"
                + " Map<String,Integer> m=new HashMap<String,Integer>(); m.put(\"a\",1); } }");
    }

    @Test void rejectsHostGenericCallMismatches() {
        assertTrue(rejects("import java.util.*; class Test{ void f(){ List<String> l=new ArrayList<String>();"
                + " l.add(42); } }").contains("No applicable overload"));
        assertTrue(rejects("import java.util.*; class Test{ void f(){ Map<String,Integer> m=new HashMap<String,Integer>();"
                + " m.put(\"a\",\"b\"); } }").contains("No applicable overload"));
    }

    @Test void rejectsWildcardAndGenericUseViolations() {
        assertTrue(rejects("import java.util.*; class Test{ void f(List<? extends Number> l){ l.add(1); } }")
                .contains("No applicable overload"));
        assertTrue(rejects("import java.util.*; class Test{ void f(List<? super Integer> l){ Integer i=l.get(0); } }")
                .contains("Cannot assign"));
        assertTrue(rejects("import java.util.*; class Test{ void f(){ List<? super Integer> l=new ArrayList<String>(); } }")
                .contains("Cannot assign"));
        assertTrue(rejects("class Test{ static <T extends Number> T pick(T t){return t;}"
                + " void f(){ Test.<String>pick(1); } }").contains("not within bounds"));
        assertTrue(rejects("class Test{ static <T> T id(T t){return t;}"
                + " void f(){ Test.<String,Integer>id(\"x\"); } }").contains("Wrong number of type arguments"));
        assertTrue(rejects("class Test{ static <T> T id(T t){return t;}"
                + " void f(){ String s=Test.<Integer>id(\"x\"); } }").contains("No applicable overload"));
        assertTrue(rejects("class Test{ static <T> T id(T t){return t;}"
                + " void f(){ String s=id(1); } }").contains("Cannot assign"));
        assertTrue(rejects("class Box<T>{ T v; } class Test{ void f(){ Box<String> b=new Box<String>(); b.v=42; } }")
                .contains("Cannot assign"));
        assertTrue(rejects("import java.util.*; class Test{ void f(List<String> l){}"
                + " void g(){ List<Integer> i=new ArrayList<Integer>(); f(i); } }").contains("No applicable overload"));
        assertTrue(rejects("import java.util.*; class Test{ List<String> f(){ return new ArrayList<Integer>(); } }")
                .contains("Cannot assign"));
        assertTrue(rejects("class Pair<K,V>{ Pair(K k,V v){} }"
                + " class Test{ void f(){ Pair<String,Integer> p=new Pair<String,Integer>(\"a\",\"b\"); } }")
                .contains("Constructor arguments do not match"));
        assertTrue(rejects("class Box<T>{ Box(T v){} } class Test{ void f(){ Box<String> b=new Box<String>(); } }")
                .contains("No constructor"));
        assertTrue(rejects("class Box<T>{} class Test{ void f(){ Box<String>[] a=new Box<String>[1]; } }")
                .contains("Generic array creation"));
        assertTrue(rejects("class Box<T>{ void f(){ T[] a=new T[1]; } }").contains("Generic array creation"));
        assertTrue(rejects("class Box<T>{ static T v; }").contains("Cannot use type parameter"));
        assertTrue(rejects("class Box<T>{ static T make(){return null;} }").contains("Cannot use type parameter"));
        assertTrue(rejects("import java.util.*; class Test{ void f(Object o){ if(o instanceof List<String>){} } }")
                .contains("parameterized type"));
    }

    @Test void substitutedTypesReachTheCursor() {
        assertEquals("java.lang.String",receiver("class Box<T>{ T get(){return null;} }"
                + " class Test{ void f(){ Box<String> b=null; b.get().| } }"));
        assertTrue(receiver("class Box<T>{ T get(){return null;} }"
                + " class Test{ void f(){ Box<Box<String>> b=null; b.get().| } }").contains("Box<java.lang.String>"));
        assertEquals("java.lang.String",receiver("class Box<T>{ T get(){return null;} }"
                + " class StringBox extends Box<String>{} class Test{ void f(){ StringBox b=null; b.get().| } }"));
        assertEquals("java.lang.Number",receiver("import java.util.*;"
                + " class Test{ void f(){ List<? extends Number> l=null; l.get(0).| } }"));
        assertEquals("java.lang.Integer",receiver("import java.util.*;"
                + " class Test{ void f(){ Map<String,Integer> m=null; m.get(\"k\").| } }"));
        assertEquals("java.lang.String",receiver("import java.util.*; class Test{"
                + " static <T> List<T> listOf(T t){return null;} void f(){ listOf(\"a\").get(0).| } }"));
        assertEquals("java.lang.String",receiver("record R<T>(T v){} class Test{ void f(){ R<String> r=null; r.v().| } }"));
    }

    @Test void genericExecutionStillUsesErasure() {
        String code = "class Box<T>{ T v; void set(T x){v=x;} T get(){return v;} }"
                + "class Test{"
                + "  static int main(String[] a){"
                + "    Box<String> b=new Box<String>(); b.set(\"hello\"); return b.get().length();"
                + "  }"
                + "}";
        assertEquals(5,new JavaSession().execute(new Source("Test.java", code)));
        String inherited = "class Box<T>{ T v; void set(T x){v=x;} T get(){return v;} }"
                + "class StringBox extends Box<String>{}"
                + "class Test{ static String main(String[] a){ StringBox b=new StringBox(); b.set(\"ok\"); return b.get(); } }";
        assertEquals("ok",new JavaSession().execute(new Source("Test.java", inherited)));
    }
}
