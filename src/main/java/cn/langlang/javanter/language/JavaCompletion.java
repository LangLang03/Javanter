package cn.langlang.javanter.language;

import cn.langlang.javanter.parser.BlockCache;
import cn.langlang.javanter.ast.misc.SourceTypes;
import cn.langlang.javanter.lexer.Lexer;
import java.util.*;
import static cn.langlang.javanter.language.Symbols.*;
import static cn.langlang.javanter.language.Symbols.Kind.*;
import static java.lang.reflect.Modifier.isPrivate;
import static java.lang.reflect.Modifier.isPublic;
import static java.lang.reflect.Modifier.isStatic;

/** An isolated cursor query over an existing project snapshot. */
public final class JavaCompletion {
    public record Edit(int start, int end, String value, int caret, int importAt, String header) {}
    public record Choice(String label, String detail, Kind kind, Edit edit, int rank) {}
    private final TypeEngine engine;
    private final CompletionSite site;
    private final Symbols project;
    private final ClassIndex index;
    private final SourceTypes names;
    private final String file, text;
    private final Map<String,Choice> choices = new HashMap<>();
    private final String owner;

    public static List<Choice> complete(String text, int caret, String file, Symbols project, ClassIndex index) {
        return complete(text,caret,file,project,index,null);
    }
    static List<Choice> complete(String text, int caret, String file, Symbols project, ClassIndex index, BlockCache previous) {
        try {
            var site = CompletionSite.at(text,caret,project,file,previous);
            if (site == null || Thread.currentThread().isInterrupted()) return Collections.emptyList();
            return new JavaCompletion(site,text,file,project,index).suggest();
        } catch (StackOverflowError tooDeep) { return Collections.emptyList(); }
    }

    private JavaCompletion(CompletionSite at, String text, String file, Symbols project, ClassIndex index) {
        this.site = at; this.file = file; this.text = text; this.project = project; this.index = index;
        engine = site.engine(project,file);
        names = engine.names;
        owner = engine.owner;
    }

    private List<Choice> suggest() {
        if (site.importing()) {
            packages(site.qualifier());
            var q = site.qualifier();
            if (!q.isEmpty()) for (Member m : engine.members(engine.lookup(q))) if (isStatic(m.flags())) offer(m,1);
        } else {
            var scope = site.scope();
            if (site.member()) {
                var target = scope != null && scope.receiver() != null ? engine.infer(scope.receiver()) : engine.resolve(site.qualifier());
                if (target == null) {
                    if (!site.qualifier().isEmpty() && !site.reference()) packages(site.qualifier());
                }
                else for (var m : engine.members(target.type())) {
                    if (site.reference() ? m.isMethod() && (target.staticOnly() || !isStatic(m.flags())) :
                            target.staticOnly() == isStatic(m.flags())) offer(m,0);
                }
            } else {
                if (scope != null) scope.locals().forEach((key,t) -> add(key,engine.localType(t).display(true),VARIABLE,key,null,0,false));
                if (scope != null) for (String p : scope.parameters()) add(p,"",CLASS,p,null,1,false);
                for (var m : engine.implicit()) offer(m,2);
                for (String word : Lexer.keywords()) if (!word.equals("const") && !word.equals("goto"))
                    add(word,"",KEYWORD,word,null,3,false);
                for (var imp : site.unit().getImports()) if (!imp.isStatic() && !imp.isAsterisk()) {
                    var cls = engine.host(imp.getName());
                    if (cls != null) offerType(imp.getName(),kind(cls.getModifiers()));
                }
                for (var d : engine.active.all()) offerType(d.qualified(),d.kind());
                for (var d : project.all()) if (!d.file().equals(file) && visible(d)) offerType(d.qualified(),d.kind());
                index.matching(site.prefix(),entry -> offerType(entry.name(),kind(entry.flags())));
                if (index.size() == 0) for (Class<?> cls : new Class<?>[]{System.class, String.class, Math.class,
                        Object.class, Integer.class, List.class, ArrayList.class, Map.class, HashMap.class, StringBuilder.class})
                    offerType(cls.getName(),kind(cls.getModifiers()));
            }
        }
        var result = new ArrayList<>(choices.values());
        result.sort(Comparator.comparingInt(Choice::rank).thenComparing(Choice::label).thenComparing(Choice::detail));
        return result;
    }

    private boolean visible(Decl d) {
        return !isPrivate(d.type().getModifiers()) && (isPublic(d.type().getModifiers()) ||
                d.names().packageName().equals(names.packageName()));
    }
    private void packages(String path) {
        index.packages(path,p -> add(p,"",PACKAGE,p,null,0,false));
        for (var e : index.inPackage(path)) add(e.simple(),path,kind(e.flags()),e.simple(),null,1,false);
        String head = path.isEmpty() ? "" : path+".";
        for (var d : project.all()) if (d.qualified().startsWith(head) && visible(d)) {
            String tail = d.qualified().substring(head.length());
            int dot = tail.indexOf('.');
            String key = dot < 0 ? tail : tail.substring(0,dot);
            add(key,path,dot < 0 ? d.kind() : PACKAGE,key,null,1,false);
        }
    }
    private void offerType(String qualified, Kind kind) {
        String name = simple(qualified);
        if (!matches(name)) return;
        String full = qualified.replace('$','.');
        String pkg = ClassIndex.owner(full);
        String imported = names.imported(name);
        boolean known = full.equals(imported) || pkg.equals(names.packageName()) || names.packages().contains(pkg)
                || pkg.equals("java.lang") || pkg.equals(owner);
        boolean conflict = imported != null && !imported.equals(full) ||
                !known && engine.declaration(names.qualify(name)) != null;
        String value = conflict || (!known && site.importAt() < 0) ? full : name;
        String need = known || !value.equals(name) || pkg.isEmpty() ? null : full;
        int rank = engine.declaration(full) != null || full.equals(imported) ? 1 : known ? 4 : pkg.equals("java.util") ? 5 :
                pkg.startsWith("java.") ? 6 : pkg.startsWith("android.") ? 7 : 8;
        add(name,pkg,kind,value,need,rank,false);
    }
    private void offer(Member m,int rank) {
        if (!matches(m.name())) return;
        boolean call = m.isMethod() && !site.reference() && !site.importing();
        int next = site.end();
        while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
        call &= next == text.length() || text.charAt(next) != '(';
        add(m.label(),m.type().display(true),m.kind(),m.name()+(call ? "()" : ""),null,rank,call && m.arity()>0);
    }
    private boolean matches(String name) {
        return name.regionMatches(true,0,site.prefix(),0,site.prefix().length());
    }
    private void add(String label,String detail,Kind kind,String value,String need,int rank,boolean inside) {
        if (!matches(label) || label.contains("__jmini_cursor__")) return;
        boolean type = kind == CLASS || kind == Kind.INTERFACE || kind == Kind.ENUM;
        String key = type ? detail+"."+label : label;
        if (choices.containsKey(key)) return;
        String header = need == null ? "" : (site.importAt()==0 ? "" : "\n")+"import "+need+";"+(site.importAt()==0 ? "\n" : "");
        int cursor = site.start()+value.length()-(inside ? 1 : 0)+header.length();
        Edit edit = new Edit(site.start(),site.end(),value,cursor,site.importAt(),header);
        int score = rank + (label.startsWith(site.prefix()) ? 0 : 10);
        choices.put(key,new Choice(label,detail,kind,edit,score));
    }

}
