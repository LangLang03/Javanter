package cn.langlang.javanter;

import cn.langlang.javanter.jdk.JdkLanguage;
import cn.langlang.javanter.language.LanguageService;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JdkLanguageTest {
    @Test void compilerAttribution() throws Exception {
        String code = """
                import java.util.*;
                class Demo {
                    static <T extends Comparable<? super T>> T first(List<? extends T> xs){return xs.get(0);}
                    static void f(List<String> xs){
                        var result = xs.stream().map(String::trim).map(s -> List.of(s.length())).findFirst().orElseThrow();
                        var n = first(result).intValue();
                    }
                }
                """;
        var service = new LanguageService().update(Map.of("Demo.java",code));
        var jdk = new JdkLanguage(service);
        assertEquals(List.of(),jdk.errors());
        int start = code.indexOf("first(result)");
        var call = jdk.expression("Demo.java",start,start+"first(result)".length()).orElseThrow();
        assertEquals("java.lang.Integer",call.type());
        assertTrue(call.instantiatedSignature().contains("java.lang.Integer"));
        assertEquals("java.lang.Integer",jdk.receiverType("Demo.java",code.indexOf("intValue")).orElseThrow());
        assertEquals(code.indexOf("static <T"),jdk.definition("Demo.java",start).orElseThrow().start());
        assertTrue(jdk.expressions().stream().anyMatch(e -> e.type().equals("java.util.List<java.lang.Integer>")));
    }
    @Test void ambiguous() throws Exception {
        var jdk = new JdkLanguage(Map.of("B.java","class B {void f(String s){} void f(Long x){} void g(){f(null);}}"));
        assertTrue(jdk.errors().stream().anyMatch(e -> e.code().contains("ambiguous")));
    }
}
