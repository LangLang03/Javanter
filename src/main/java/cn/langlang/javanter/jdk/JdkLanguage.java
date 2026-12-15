package cn.langlang.javanter.jdk;

import cn.langlang.javanter.language.LanguageService;
import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.tools.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Optional JDK attribution for standard Java compilation units, isolated from the Android core. */
public final class JdkLanguage {
    public record ExpressionInfo(String file, int start, int end, String type, String declaration,
                                 String instantiatedSignature) {}
    public record Problem(String file,long start,long end,String code,String message) {}
    private final List<ExpressionInfo> expressions = new ArrayList<>();
    private final List<Problem> problems = new ArrayList<>();
    private final Map<LanguageService.Range,LanguageService.Range> references = new LinkedHashMap<>();
    private final Map<String,String> sources;
    private final Map<URI,String> paths = new HashMap<>();
    private static final class Input extends SimpleJavaFileObject {
        private final String source;
        Input(URI uri,String source) { super(uri,Kind.SOURCE); this.source=source; }
        @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
    }
    public JdkLanguage(LanguageService project) throws IOException { this(project.sources()); }
    public JdkLanguage(Map<String,String> sources) throws IOException {
        this.sources = Map.copyOf(sources);
        if (sources.isEmpty()) return;
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler==null) throw new IllegalStateException("Full JDK required for javac attribution");
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var inputs = new ArrayList<Input>();
        for (var file:sources.entrySet()) {
            String name = file.getKey().replace('\\','/');
            String leaf = name.substring(name.lastIndexOf('/')+1);
            if (!leaf.endsWith(".java")) leaf += ".java";
            URI uri;
            try { uri = new URI("mem",null,"/"+inputs.size()+"/"+leaf,null); }
            catch (java.net.URISyntaxException invalid) { throw new IllegalArgumentException(name,invalid); }
            paths.put(uri,file.getKey());
            inputs.add(new Input(uri,file.getValue()));
        }
        try (var manager=compiler.getStandardFileManager(diagnostics,Locale.ROOT,StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null,manager,diagnostics,
                    List.of("-proc:none","-implicit:none","-Xlint:none"),null,inputs);
            var units = task.parse();
            task.analyze();
            var trees = Trees.instance(task);
            var positions = trees.getSourcePositions();
            var declarations = new HashMap<Element,LanguageService.Range>();
            var uses = new LinkedHashMap<LanguageService.Range,Element>();
            for (var unit:units) {
                String file = paths.get(unit.getSourceFile().toUri());
                new TreePathScanner<Void,Void>() {
                    @Override public Void scan(Tree node,Void ignored) {
                        if (node==null || node==unit) return super.scan(node,ignored);
                        int start = (int) positions.getStartPosition(unit,node);
                        int end = (int) positions.getEndPosition(unit,node);
                        if (start<0 || end<=start) return super.scan(node,ignored);
                        var path = new TreePath(getCurrentPath(),node);
                        if (node instanceof ExpressionTree || node instanceof VariableTree || node instanceof MethodTree || node instanceof ClassTree) {
                            Element element = trees.getElement(path);
                            TypeMirror mirror = trees.getTypeMirror(path);
                            String type = mirror==null || mirror.getKind()==TypeKind.ERROR ? "" : mirror.toString();
                            String declaration = element==null ? "" : element.getEnclosingElement()+"#"+element;
                            String signature = "";
                            if (node instanceof MethodInvocationTree call) {
                                TypeMirror selected = trees.getTypeMirror(new TreePath(path,call.getMethodSelect()));
                                if (selected!=null) signature = selected.toString();
                            }
                            expressions.add(new ExpressionInfo(file,start,end,type,declaration,signature));
                            if (element!=null) {
                                var range = new LanguageService.Range(file,start,end);
                                if (node instanceof VariableTree || node instanceof ClassTree || node instanceof MethodTree)
                                    declarations.put(element,range);
                                if (node instanceof IdentifierTree || node instanceof MemberSelectTree || node instanceof MemberReferenceTree) {
                                    int from = end-element.getSimpleName().length();
                                    if (from>=start && sources.get(file).startsWith(element.getSimpleName().toString(),from))
                                        uses.put(new LanguageService.Range(file,from,end),element);
                                }
                            }
                        }
                        return super.scan(node,ignored);
                    }
                }.scan(unit,null);
            }
            uses.forEach((location,element) -> {
                if (declarations.containsKey(element)) references.put(location,declarations.get(element));
            });
        }
        for (var d:diagnostics.getDiagnostics()) if (d.getKind()==Diagnostic.Kind.ERROR) {
            problems.add(new Problem(d.getSource()==null?null:paths.get(d.getSource().toUri()),d.getStartPosition(),
                    d.getEndPosition(),d.getCode(),d.getMessage(Locale.ROOT)));
        }
    }
    public List<Problem> errors() { return List.copyOf(problems); }
    public List<ExpressionInfo> expressions() { return List.copyOf(expressions); }
    /** Exact source span of a call, variable declaration, lambda, or any other Java expression. */
    public Optional<ExpressionInfo> expression(String file,int start,int end) {
        return expressions.stream().filter(e -> e.file.equals(file) && e.start==start && e.end==end).findFirst();
    }
    /** Resolved receiver of a member access, even when the member is still being typed. */
    public Optional<String> receiverType(String file,int caret) {
        String text = sources.get(file);
        if (text==null || caret<0 || caret>text.length()) return Optional.empty();
        while (caret>0 && Character.isJavaIdentifierPart(text.charAt(caret-1))) caret--;
        if (caret==0 || text.charAt(--caret)!='.') return Optional.empty();
        while (caret>0 && Character.isWhitespace(text.charAt(caret-1))) caret--;
        int end = caret;
        return expressions.stream().filter(e -> e.file.equals(file) && e.end==end && !e.type.isEmpty())
                .min(Comparator.comparingInt(ExpressionInfo::start)).map(ExpressionInfo::type);
    }
    /** Full declaration span for a resolved identifier, member selection or method reference. */
    public Optional<LanguageService.Range> definition(String file,int offset) {
        return references.entrySet().stream().filter(e -> e.getKey().file().equals(file) && e.getKey().start()<=offset && offset<e.getKey().end())
                .map(Map.Entry::getValue).findFirst();
    }
}
