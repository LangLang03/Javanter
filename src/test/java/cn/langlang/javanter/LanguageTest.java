package cn.langlang.javanter;

import cn.langlang.javanter.api.*;
import cn.langlang.javanter.language.*;
import cn.langlang.javanter.debug.Debugger;
import static cn.langlang.javanter.debug.Debugger.Command.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LanguageTest {
    private static final String MAIN = "Main.java";
    private static LanguageService project(String text) { return new LanguageService().update(Map.of(MAIN,text)); }
    private static void receiver(String type,String code) {
        var file = project(code.replace("|",""));
        assertEquals(type,file.receiverType(MAIN,code.indexOf('|')).orElse(""),code);
    }
    @Test void hostAndProjectDefinitions() throws Exception {
        String code = "import java.util.List; class Example { String a; void run(List<String> words){ "
                + "System.out.println(words.get(0).trim()); this.a = String.valueOf(42); } }";
        var file = project(code);
        assertEquals(List.class,file.hostDefinition(MAIN,code.indexOf("List")).orElseThrow().owner());
        assertEquals(String.class,file.hostDefinition(MAIN,code.indexOf("String")).orElseThrow().owner());
        assertEquals(System.class,file.hostDefinition(MAIN,code.indexOf("System")).orElseThrow().owner());
        assertEquals("out",file.hostDefinition(MAIN,code.indexOf("out")).orElseThrow().field());
        assertEquals(java.io.PrintStream.class.getMethod("println",String.class),
                file.hostDefinition(MAIN,code.indexOf("println")).orElseThrow().method());
        assertEquals(List.class.getMethod("get",int.class),file.hostDefinition(MAIN,code.indexOf("get")).orElseThrow().method());
        assertEquals(String.class.getMethod("trim"),file.hostDefinition(MAIN,code.indexOf("trim")).orElseThrow().method());
        assertEquals(String.class.getMethod("valueOf",int.class),file.hostDefinition(MAIN,code.indexOf("valueOf")).orElseThrow().method());
        assertEquals(code.indexOf("a;"),file.definition(MAIN,code.indexOf("a =")).orElseThrow().start());
        assertTrue(file.hostDefinition(MAIN,code.indexOf("a =")).isEmpty());
        assertTrue(project("String x = \"String\";").hostDefinition(MAIN,13).isEmpty());
    }
    @Test void outlinePreservesGenericsAndLocatesOverloads() throws Exception {
        var method = List.class.getMethod("get",int.class);
        var list = HostOutline.generate(new LanguageService.HostSymbol(List.class,null,method));
        assertTrue(list.source().contains("interface List<E> extends Collection<E>"));
        assertTrue(list.source().split("\n")[list.row()].contains("E get(int arg0);"));
        assertFalse(list.source().contains(") {"));
        var field = HostOutline.generate(new LanguageService.HostSymbol(System.class,"out",null));
        assertTrue(field.source().split("\n")[field.row()].contains("PrintStream out;"));
        var format = String.class.getMethod("format",String.class,Object[].class);
        var type = HostOutline.generate(new LanguageService.HostSymbol(String.class,null,format));
        assertTrue(type.source().split("\n")[type.row()].contains("format(String arg0, Object... arg1);"));
        assertTrue(type.source().contains("String(char[] arg0);"));
    }
    @Test void recoveredNavigationIsReadOnly() {
        String code = "class A { String field; void run(){ field.trim(); int x = ; } }";
        var file = project(code);
        assertEquals(code.indexOf("field"),file.definition(MAIN,code.lastIndexOf("field")).orElseThrow().start());
        assertEquals(String.class,file.hostDefinition(MAIN,code.indexOf("trim")).orElseThrow().owner());
        assertThrows(IllegalStateException.class,() -> file.rename(MAIN,code.indexOf("field"),"other"));
    }
    @Test void nestedHostTypes() {
        receiver("java.lang.String","import java.util.*; Map<Integer,List<String>> names; names.get(1).get(0).|");
        receiver("java.lang.String","var a = List.of(\"hi\"); var b = a.get(0); b.trim().|");
        receiver("java.lang.Number","List<? extends Number> a; a.get(0).|");
        receiver("java.lang.Object","List<? super Integer> a; a.get(0).|");
        receiver("java.lang.String","var x = new ArrayList<>(List.of(\"a\")); x.get(0).|");
        receiver("java.lang.Integer","var xs = List.of(1,2); for(var x:xs){ x.| }");
        receiver("java.lang.String","Map<String,Integer> m; m.entrySet().iterator().next().getKey().|");
        receiver("java.lang.String","Collections.<String>emptyList().get(0).|");
        receiver("java.lang.String","String[] names; Arrays.asList(names).get(0).|");
        receiver("java.lang.String","var t=\"foo\"+1; t.|");
        receiver("java.lang.String","String[][] q; q[0][1].|");
    }
    @Test void sourceTypeArgumentsAndOverloads() {
        String body = "class Box<T> { T item; T get(){return item;} } class Sub extends Box<String>{ void f(){this.get().|} }";
        receiver("java.lang.String", body);
        String methods = "class X { static <T extends Number> T id(T t){return t;} static String f(int a){return null;} " +
                "static Integer f(String a){return null;} static Object f(Object o){return o;} static Long f(long v){return null;} " +
                "static Boolean f(Integer a){return null;} static Double f(int... a){return null;} void g(){ ";
        receiver("java.lang.String",methods+"f(1).| }}");
        receiver("java.lang.Long",methods+"f(1L).| }}");
        receiver("java.lang.Boolean",methods+"Integer x; f(x).| }}");
        receiver("java.lang.Integer",methods+"f(\"s\").| }}");
        receiver("java.lang.Double",methods+"f(1,2).| }}");
        receiver("java.lang.Integer",methods+"id(1).| }}");
        receiver("",methods+"id(\"x\").| }}");
        receiver("",methods+"f(null).| }}");
    }
    @Test void snapshots() {
        String code = "class Main { int f(){return 1;} String g(){return \"a\";} }";
        var files = new LinkedHashMap<String,String>();
        files.put(MAIN,code); files.put("B.java","class B {void test(Main m){ m.g(); }}");
        var first = new LanguageService().update(files);
        assertFalse(first.diagnostics().hasErrors());
        assertEquals(new LanguageService.Stats(0,0,0),first.update(files).stats());
        files.put(MAIN,code.replace("1","2"));
        var next = first.update(files);
        assertEquals(new LanguageService.Stats(1,1,1),next.stats());
        assertEquals(code,first.text(MAIN));
        files.put(MAIN,code.replace("g()","h()"));
        var changed = next.update(files);
        assertEquals(2,changed.stats().analyzedFiles());
        assertTrue(changed.diagnostics().hasErrors());
        files.remove(MAIN);
        assertTrue(changed.update(files).diagnostics().hasErrors());
    }
    @Test void partialTreesAndIndex() {
        var service = new LanguageService().update(Map.of("B.java","class B { String name; void bad(){ int x = ; }"));
        assertTrue(service.diagnostics().hasErrors());
        assertTrue(service.complete(MAIN,"B b; b.na",9,ClassIndex.EMPTY).stream().anyMatch(c->c.label().equals("name")));
        assertTrue(service.complete(MAIN,"// this.",8,ClassIndex.EMPTY).isEmpty());
        String text = "class X { void run(String 名字){ System.out.println(名字.tr";
        assertTrue(service.complete(MAIN,text,text.length(),ClassIndex.EMPTY).stream().anyMatch(c->c.label().equals("trim()")));
        assertEquals(List.of("A"),new JavaSession().entryPoints(List.of(new Source("A.java","class A {static void main(String[] a){}}"))));
    }
    @Test void steppingAndFrames() {
        var hits = new ArrayList<Debugger.Stop>();
        var script = new Source(MAIN,"""
                class Main {
                  static int twice(int x){
                    return x*2;
                  }
                  static int main(String[] args){
                    int n = 10;
                    int y = twice(n);
                    y = twice(y);
                    return y;
                  }
                }
                """);
        Debugger debugger = new Debugger(stop -> {
            hits.add(stop);
            return switch(stop.line()) { case 7 -> STEP_INTO; case 3 -> STEP_OUT; case 8 -> STEP_OVER; default -> CONTINUE; };
        }).breakpoint(MAIN,7);
        var session = new JavaSession().debug(debugger);
        assertEquals(40,session.execute(script));
        assertEquals(List.of(7,3,8,9),hits.stream().map(Debugger.Stop::line).toList());
        assertEquals(10,hits.get(1).locals().get("x"));
        assertFalse(hits.get(1).locals().containsKey("n"));
        assertEquals(2,hits.get(1).stack().size());
        assertEquals(7,hits.get(1).stack().get(1).getLineNumber());
        debugger.remove(MAIN,7);
        session.debug(null).main("Main").run();
        assertEquals(4,hits.size());
    }
    @Test void snippetLoop() {
        List<Debugger.Stop> hits = new ArrayList<>();
        var debugger = new Debugger(stop -> { hits.add(stop); return CONTINUE; }).breakpoint("s",3);
        debugger.pause();
        var src = new Source("s","int sum = 0;\nfor(int i=0;i<350;i++){\n sum+=i;\n}\nreturn sum;");
        assertEquals(61075,new JavaSession().debug(debugger).execute(src));
        assertEquals(351,hits.size());
        assertEquals(349,hits.get(350).locals().get("i"));
        assertEquals(60726,hits.get(350).locals().get("sum"));
    }
    @Test void semanticRename() {
        String a = "package p; public class A {public String find(int x){return null;} public Integer find(String x){return null;} }";
        String b = "import p.A; class B { void g(A a){ a.find(1); a.find(\"s\"); } }";
        var service = new LanguageService().update(Map.of("A.java",a,"B.java",b));
        var first = service.definition("B.java",b.indexOf("find")).orElseThrow();
        assertEquals(a.indexOf("find"),first.start());
        var edits = service.rename("A.java",first.start(),"query");
        assertEquals(2,edits.size());
        assertEquals(b.indexOf("find"),edits.get(0).range().start());
        assertEquals(3,service.references("A.java",a.indexOf("A ")).size());
        String text = "class X { int x; void f(int x){ this.x=x; } void g(){int x=2; x++; String s=\"x\"; /* x */} }";
        var p = project(text);
        assertEquals(2,p.references(MAIN,text.indexOf("int x")+4).size());
        assertEquals(2,p.references(MAIN,text.indexOf("x)" )).size());
        assertEquals(2,p.rename(MAIN,text.indexOf("x++"),"count").size());
        assertTrue(p.definition(MAIN,text.indexOf("/* x")+3).isEmpty());
        assertThrows(IllegalArgumentException.class,()->p.rename(MAIN,text.indexOf("x++"),"class"));
        assertThrows(IllegalArgumentException.class,()->p.rename(MAIN,text.indexOf("x++"),"s"));
        assertThrows(IllegalStateException.class,()->project("int x = ;").rename(MAIN,4,"y"));
    }
    @Test void executionUsesDeclaredArgumentAndVirtualReceiver() {
        var code = """
                class Base {
                  String pick(Object x){return "base";}
                  String pick(String x){return "wrong";}
                }
                class Child extends Base { String pick(Object x){return "child";} }
                class Demo {
                  static String id(Integer x){return "boxed";}
                  static String id(long x){return "long";}
                  static String main(String[] a){
                    Object x="txt"; Base b = new Child();
                    return b.pick(x) + id(1);
                  }
                }
                """;
        assertEquals("childlong",new JavaSession().execute(code));
    }
    @Test void callbacks() {
        receiver("java.lang.Integer","List<String> list; list.stream().map(s -> s.length()).findFirst().get().|");
        receiver("java.lang.Integer","List<String> list; list.stream().map(String::length).findFirst().get().|");
        receiver("java.lang.String","List<String> list; list.stream().map(s -> s.tr|);");
        receiver("java.lang.String","List<String> list; list.stream().map(String::trim).findFirst().get().|");
    }
}
