package cn.langlang.javanter.language;

import cn.langlang.javanter.analyzer.*;
import cn.langlang.javanter.lexer.*;
import cn.langlang.javanter.language.LanguageService.Range;
import cn.langlang.javanter.language.LanguageService.HostSymbol;
import java.util.*;

/** Build lazily. No references are resolved from spelling alone. */
final class ReferenceIndex {
    private final Map<Range,Range> targets = new LinkedHashMap<>();
    private final Map<Range,HostSymbol> hosts = new LinkedHashMap<>();
    private final Map<Range,String> names = new LinkedHashMap<>();
    private final Set<Range> uncertain = new HashSet<>();
    private record Document(List<Token> tokens, int[] lines, String text) {
        Document(String text) {
            this(new Lexer(text).scanTokens(),lineStarts(text),text);
        }
        private static int[] lineStarts(String text) {
            int count = 1;
            for (int i=0;i<text.length();i++) if (text.charAt(i)=='\n') count++;
            int[] starts = new int[count];
            for (int i=0,j=1;i<text.length();i++) if (text.charAt(i)=='\n') starts[j++]=i+1;
            return starts;
        }
        private int offset(Token token) {
            return token.getLine()<=0 || token.getLine()>lines.length ? -1 : lines[token.getLine()-1]+token.getColumn()-1;
        }
        Range range(String file,Token token,String name) {
            int offset = offset(token);
            if (offset<0) return null;
            if (!name.equals(token.getLexeme())) {
                // Type declarations start on the class keyword. Imports and qualified types start on the first segment.
                int i = Collections.binarySearch(tokens,token,Comparator.comparingInt(this::offset));
                if (i<0) return null;
                for (;i<tokens.size();i++) {
                    var t = tokens.get(i);
                    if (t.getType()==TokenType.SEMICOLON || t.getType()==TokenType.LBRACE) return null;
                    if (t.getLexeme().equals(name)) { offset = offset(t); break; }
                }
            }
            return text.startsWith(name,offset)?new Range(file,offset,offset+name.length()):null;
        }
    }
    ReferenceIndex(Map<String,String> texts,Map<String,References> refs) {
        var definitions = new IdentityHashMap<Token,Range>();
        var docs = new LinkedHashMap<String,Document>();
        refs.forEach((file,ref) -> {
            var doc = new Document(texts.get(file));
            docs.put(file,doc);
            ref.hosts().forEach((token,host) -> {
                var range = doc.range(file,token,host.name());
                if (range!=null) hosts.put(range,host);
            });
            ref.declarations().forEach((token,name) -> {
                var range = doc.range(file,token,name);
                if (range!=null) { definitions.put(token,range); names.put(range,name); }
            });
        });
        refs.forEach((file,ref) -> ref.uses().forEach((token,definition) -> {
            var target = definitions.get(definition);
            if (target==null) return;
            var range = docs.get(file).range(file,token,names.get(target));
            if (range==null) uncertain.add(target);
            else targets.put(range,target);
        }));
    }
    Optional<Range> at(String file,int caret) { return find(targets,file,caret); }
    Optional<HostSymbol> hostAt(String file,int caret) { return find(hosts,file,caret); }
    private static <T> Optional<T> find(Map<Range,T> entries,String file,int caret) {
        for (var e:entries.entrySet()) {
            var r = e.getKey();
            if (r.file().equals(file) && caret>=r.start() && caret<=r.end()) return Optional.of(e.getValue());
        }
        return Optional.empty();
    }
    List<Range> uses(Range target) {
        List<Range> result = new ArrayList<>();
        targets.forEach((range,to) -> { if (to.equals(target)) result.add(range); });
        result.sort(Comparator.comparing(Range::file).thenComparingInt(Range::start));
        return result;
    }
    void check(Range target,String replacement) {
        if (uncertain.contains(target)) throw new IllegalStateException("Unresolved source coordinate");
        if (replacement.isEmpty() || !Character.isJavaIdentifierStart(replacement.charAt(0)) ||
                Lexer.keywords().contains(replacement) || replacement.equals("_")) throw new IllegalArgumentException("Invalid name");
        for (int i=1;i<replacement.length();i++) if (!Character.isJavaIdentifierPart(replacement.charAt(i)))
            throw new IllegalArgumentException("Invalid name");
        if (names.containsValue(replacement) && !names.get(target).equals(replacement))
            throw new IllegalArgumentException("Potential name collision: "+replacement);
    }
}
