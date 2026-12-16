package cn.langlang.javanter.language;

import cn.langlang.javanter.analyzer.*;
import cn.langlang.javanter.annotation.DataAnnotationProcessor;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.lexer.*;
import cn.langlang.javanter.parser.*;
import java.util.*;

/** A project snapshot. Updates replace the source set and leave in-flight readers on the old version. */
public final class LanguageService {
    public record Stats(int parsedFiles, int reusedBlocks, int analyzedFiles) {}
    private record Document(String text, ParsedSource tree, BlockCache cache, Diagnostic error) {
        List<String> surface() { return error == null ? cache.surface() : Collections.emptyList(); }
    }
    private final Map<String,Document> documents;
    private final Map<String,Analysis> reports;
    private final Symbols symbols;
    private final Stats stats;
    private final boolean dataAnnotations;

    public LanguageService() { this(false); }
    public LanguageService(boolean dataAnnotations) {
        this.dataAnnotations = dataAnnotations;
        documents = Collections.emptyMap();
        symbols = new Symbols();
        reports = Collections.emptyMap();
        stats = new Stats(0,0,0);
    }
    public LanguageService update(Map<String,String> sources) { return new LanguageService(this,sources); }
    private LanguageService(LanguageService previous, Map<String,String> sources) {
        dataAnnotations = previous.dataAnnotations;
        var docs = new LinkedHashMap<String,Document>();
        symbols = new Symbols();
        var files = new ArrayList<StaticAnalyzer.File>();
        var reuse = new HashMap<String,Analysis>();
        int parsed = 0, blocks = 0;
        boolean invalidate = !sources.keySet().equals(previous.documents.keySet());
        for (var entry:sources.entrySet()) {
            String file = Objects.requireNonNull(entry.getKey());
            String text = Objects.requireNonNull(entry.getValue());
            var old = previous.documents.get(file);
            var doc = old;
            if (old==null || !text.equals(old.text)) {
                doc = parse(file,text,old==null?null:old.cache);
                parsed++;
                if (doc.cache!=null) blocks += doc.cache.reused();
                if (old==null || doc.error!=null || old.error!=null || !doc.surface().equals(old.surface())) invalidate = true;
            } else if (doc.error==null) reuse.put(file,previous.reports.get(file));
            docs.put(file,doc);
            if (doc.tree!=null) symbols.add(file,doc.tree.unit());
            if (doc.error==null) files.add(new StaticAnalyzer.File(file,doc.tree));
        }
        if (invalidate || !new ArrayList<>(sources.keySet()).equals(new ArrayList<>(previous.documents.keySet()))) reuse.clear();
        documents = Collections.unmodifiableMap(docs);
        stats = new Stats(parsed,blocks,files.size()-reuse.size());
        reports = new LinkedHashMap<>();
        if (files.size()!=reuse.size()) {
            var interpreter = new Interpreter();
            if (dataAnnotations) interpreter.addAnnotationProcessor(new DataAnnotationProcessor());
            var results = StaticAnalyzer.analyzeFiles(files,interpreter,Collections.singleton("args"),symbols,reuse);
            for (int i=0;i<files.size();i++) reuse.put(files.get(i).name(),results.get(i));
        }
        docs.forEach((file,doc) -> reports.put(file,doc.error==null ? reuse.get(file) :
                new Analysis(Collections.singletonList(doc.error),Collections.emptyList())));
    }
    private static Document parse(String file,String text,BlockCache previous) {
        List<Token> tokens = null;
        Diagnostic error;
        try {
            tokens = new Lexer(text).scanTokens();
            var cache = new BlockCache(tokens);
            var parsed = new Parser(new ArrayList<>(tokens)).parseSource(previous,cache);
            return new Document(text,parsed,cache,null);
        } catch (Parser.ParseError e) {
            Token t = e.getToken();
            error = new Diagnostic(Diagnostic.Severity.ERROR,t.getLine(),t.getColumn(),file,null,null,e.detail(),Diagnostic.Code.SYNTAX);
        } catch (Lexer.LexerException e) {
            error = new Diagnostic(Diagnostic.Severity.ERROR,e.line(),e.column(),file,null,null,e.getMessage(),Diagnostic.Code.LEXICAL);
        }
        return new Document(text,tokens==null?null:recover(tokens),null,error);
    }
    // Retain declarations in unfinished files. Recovered trees never reach execution or strict lint.
    private static ParsedSource recover(List<Token> tokens) {
        int depth = 0;
        for (var token:tokens) {
            if (token.getType()==TokenType.LBRACE) depth++;
            if (token.getType()==TokenType.RBRACE) depth--;
        }
        if (depth<0 || depth>256) return null;
        for (int i=0;i<depth;i++) tokens.add(tokens.size()-1,new Token(TokenType.RBRACE,"}",null,0,0));
        for (int attempt=0;attempt<5;attempt++) {
            try { return new Parser(new ArrayList<>(tokens)).parseSource(); }
            catch (Parser.ParseError e) {
                int at = tokens.indexOf(e.getToken());
                if (at<0) return null;
                int start = at, end = at;
                while (start>0 && !boundary(tokens.get(start-1))) start--;
                while (end<tokens.size()-1 && !boundary(tokens.get(end))) end++;
                if (tokens.get(end).getType()==TokenType.SEMICOLON) end++;
                if (start>=end) return null;
                tokens.subList(start,end).clear();
            }
        }
        return null;
    }
    private static boolean boundary(Token t) {
        return t.getType()==TokenType.LBRACE || t.getType()==TokenType.RBRACE || t.getType()==TokenType.SEMICOLON;
    }
    public Stats stats() { return stats; }
    public Analysis diagnostics() { return Analysis.combine(new ArrayList<>(reports.values())); }
    public List<JavaCompletion.Choice> complete(String file, String buffer, int caret, ClassIndex index) {
        var doc = documents.get(file);
        return JavaCompletion.complete(buffer,caret,file,symbols,index,doc==null?null:doc.cache);
    }
    public List<JavaCompletion.Choice> complete(String file,int caret) {
        return complete(file,text(file),caret,ClassIndex.standard());
    }
    /** Method or constructor overloads at the caret's call site. */
    public Optional<SignatureHelp> signatures(String file,int caret) {
        var doc = documents.get(file);
        if (doc == null) throw new IllegalArgumentException("Unknown file: "+file);
        try {
            var site = CompletionSite.at(doc.text,caret,symbols,file,doc.cache);
            if (site == null || site.argument() < 0 || Thread.currentThread().isInterrupted())
                return Optional.empty();
            var engine = site.engine(symbols,file);
            var signatures = new ArrayList<SignatureHelp.Signature>();
            String name;
            if (site.call() != null) {
                name = site.call().getMethodName();
                for (var member : engine.callable(site.call())) {
                    if (!engine.acceptsPrefix(member,site.call(),site.argument())) continue;
                    signatures.add(new SignatureHelp.Signature(member.label(),member.type().display(true),
                            member.owner(),member.javadoc()));
                }
            } else if (site.creation() != null) {
                var type = site.creation().getType();
                if (type == null) return Optional.empty();
                name = type.getName();
                for (var label : engine.constructorLabels(type,site.argument()))
                    signatures.add(new SignatureHelp.Signature(label,name,name,null));
            } else {
                return Optional.empty();
            }
            return signatures.isEmpty() ? Optional.empty()
                    : Optional.of(new SignatureHelp(name,signatures,site.argument()));
        } catch (StackOverflowError tooDeep) {
            return Optional.empty();
        }
    }
    public Map<String,String> sources() {
        var result = new LinkedHashMap<String,String>();
        documents.forEach((file,doc) -> result.put(file,doc.text));
        return Collections.unmodifiableMap(result);
    }
    public String text(String file) {
        var doc = documents.get(file);
        if (doc==null) throw new IllegalArgumentException("Unknown file: "+file);
        return doc.text;
    }
    public Optional<String> receiverType(String file,int caret) {
        var doc = documents.get(file);
        var site = CompletionSite.at(text(file),caret,symbols,file,doc.cache);
        if (site==null || !site.member()) return Optional.empty();
        var engine = site.engine(symbols,file);
        var target = site.scope()!=null && site.scope().receiver()!=null ? engine.infer(site.scope().receiver()) : engine.resolve(site.qualifier());
        return target==null || target.type().unknown()?Optional.empty():Optional.of(target.type().display(false));
    }

    /** Half-open UTF-16 offsets in the exact source snapshot passed to update. */
    public record Range(String file,int start,int end) {}
    public record Change(Range range,String replacement) {}
    private volatile ReferenceIndex index;
    private synchronized ReferenceIndex references() {
        if (index==null) {
            var texts = new LinkedHashMap<String,String>();
            var refs = new LinkedHashMap<String,References>();
            documents.forEach((file,doc) -> {
                if (doc.tree==null) return;
                texts.put(file,doc.text);
                refs.put(file,References.collect(new StaticAnalyzer.File(file,doc.tree),symbols));
            });
            index = new ReferenceIndex(texts,refs);
        }
        return index;
    }
    public Optional<Range> definition(String file,int caret) { return references().at(file,caret); }
    /** A loaded class, one of its fields, or the exact overload selected at a call site. */
    public record HostSymbol(Class<?> owner, String field, java.lang.reflect.Method method) {
        public String name() {
            return method!=null ? method.getName() : field!=null ? field : owner.getSimpleName();
        }
    }
    public Optional<HostSymbol> hostDefinition(String file,int caret) { return references().hostAt(file,caret); }
    /** Includes the declaration. */
    public List<Range> references(String file,int caret) {
        return definition(file,caret).map(references()::uses).orElseGet(Collections::emptyList);
    }
    /** Edits are ordered from the end of each file. This never writes to the filesystem. */
    public List<Change> rename(String file,int caret,String replacement) {
        for (var doc:documents.values()) if (doc.error!=null || doc.text.contains("\\u"))
            throw new IllegalStateException("Rename needs complete sources with unambiguous coordinates");
        var target = definition(file,caret).orElseThrow(() -> new IllegalArgumentException("Unresolved declaration"));
        references().check(target,replacement);
        var uses = references().uses(target);
        Collections.reverse(uses);
        return TypeRef.map(uses,range -> new Change(range,replacement));
    }
}
