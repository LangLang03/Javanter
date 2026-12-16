package cn.langlang.javanter.language;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.parser.BlockCache;
import cn.langlang.javanter.ast.misc.SourceTypes;
import cn.langlang.javanter.lexer.Lexer;
import java.util.*;
import static cn.langlang.javanter.language.Symbols.*;
import static cn.langlang.javanter.language.Symbols.Kind.*;
import static java.lang.reflect.Modifier.isInterface;
import static java.lang.reflect.Modifier.isPrivate;
import static java.lang.reflect.Modifier.isProtected;
import static java.lang.reflect.Modifier.isPublic;
import static java.lang.reflect.Modifier.isStatic;

/** An isolated cursor query over an existing project snapshot. */
public final class JavaCompletion {
    public record Edit(int start, int end, String value, int caret, int importAt, String header) {}
    public record Choice(String label, String detail, Kind kind, Edit edit, int rank,
                         String owner, String visibility, boolean deprecated, String declaration, String documentation) {}
    private static final int EMPTY_TYPE_LIMIT = 300;
    private static final List<String> COMMON_ANNOTATIONS = List.of(
            "java.lang.Deprecated", "java.lang.Override", "java.lang.SuppressWarnings",
            "java.lang.FunctionalInterface", "java.lang.SafeVarargs",
            "java.lang.annotation.Retention", "java.lang.annotation.Target",
            "java.lang.annotation.Documented", "java.lang.annotation.Inherited",
            "java.lang.annotation.Repeatable");
    private final TypeEngine engine;
    private final CompletionSite site;
    private final Symbols project;
    private final ClassIndex index;
    private final SourceTypes names;
    private final String file, text;
    private final Map<String,Choice> choices = new HashMap<>();
    private final String owner;
    private TypeRef expected;
    private boolean expectedResolved;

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
        } else if (site.annotation()) {
            annotations();
        } else if (site.caseLabel() && !site.member() && site.scope() != null && site.scope().caseSelector() != null) {
            caseConstants(site.scope().caseSelector());
        } else if (site.type()) {
            types();
        } else if (site.member()) {
            members();
        } else {
            expressions();
        }
        var result = new ArrayList<>(choices.values());
        result.sort(Comparator.comparingInt(Choice::rank).thenComparing(Choice::label).thenComparing(Choice::detail));
        return result;
    }

    private void members() {
        var scope = site.scope();
        var target = scope != null && scope.receiver() != null ? engine.infer(scope.receiver()) : engine.resolve(site.qualifier());
        if (target == null) {
            if (!site.qualifier().isEmpty() && !site.reference()) packages(site.qualifier());
            return;
        }
        if (site.caseLabel()) {
            // A case label only accepts enum constants (or `null` for reference switches).
            for (var m : engine.members(target.type())) if (m.kind() == ENUM_MEMBER) offer(m,0);
            return;
        }
        for (var m : engine.members(target.type())) {
            if (site.reference() ? m.isMethod() && (target.staticOnly() || !isStatic(m.flags())) :
                    target.staticOnly() == isStatic(m.flags())) offer(m,0);
        }
    }

    private void expressions() {
        var scope = site.scope();
        if (scope != null) {
            scope.locals().forEach((key,type) ->
                    add(key,type == null ? "" : engine.localType(type).display(true),VARIABLE,key,null,0,false,
                            type == null ? null : engine.localType(type),null,"local",false,
                            type == null ? key : engine.localType(type).display(true)+" "+key,null));
            for (String parameter : scope.parameters())
                add(parameter,"",TYPE_PARAMETER,parameter,null,1,false,null,null,"type parameter",false,parameter,null);
        }
        for (var m : engine.implicit()) {
            // Bare completion lists the cursor's own scope; the global System/Math
            // convenience members would bury it, so they stay behind a typed prefix.
            if (site.prefix().isEmpty()
                    && (m.owner().equals("java.lang.System") || m.owner().equals("java.lang.Math"))) continue;
            offer(m,2);
        }
        for (String word : Lexer.keywords()) if (!word.equals("const") && !word.equals("goto"))
            add(word,"",KEYWORD,word,null,3,false);
        for (var imp : site.unit().getImports()) if (!imp.isStatic() && !imp.isAsterisk()) {
            var cls = engine.host(imp.getName());
            if (cls != null) offerType(imp.getName(),kind(cls.getModifiers()));
        }
        for (var d : engine.active.all()) if (allowed(d.qualified(),d.kind())) offerType(d.qualified(),d.kind());
        for (var d : project.all()) if (!d.file().equals(file) && visible(d) && allowed(d.qualified(),d.kind()))
            offerType(d.qualified(),d.kind());
        // A bare completion (no prefix) lists names in scope; indexed types stay for type positions.
        if (!site.prefix().isEmpty()) typedIndex();
    }

    private void types() {
        for (var d : engine.active.all()) if (allowed(d.qualified(),d.kind())) offerType(d.qualified(),d.kind());
        for (var d : project.all()) if (!d.file().equals(file) && visible(d) && allowed(d.qualified(),d.kind()))
            offerType(d.qualified(),d.kind());
        typedIndex();
    }
    private boolean allowed(String qualified, Kind kind) {
        if ((site.catchType() || site.throwsType()) && !throwable(qualified)) return false;
        if (!site.implementsType()) return true;
        if (kind == ANNOTATION) return false;
        if (kind == INTERFACE) return true;
        var type = engine.host(qualified);
        return type != null && type.isInterface();
    }

    private void annotations() {
        for (var d : engine.active.all()) if (d.kind() == ANNOTATION) offerType(d.qualified(),ANNOTATION);
        for (var d : project.all()) if (!d.file().equals(file) && d.kind() == ANNOTATION && visible(d))
            offerType(d.qualified(),ANNOTATION);
        if (index.size() > 0) index.matching(site.prefix(), entry -> {
            if (entry.annotation()) offerType(entry.name(),ANNOTATION);
        });
        for (String name : COMMON_ANNOTATIONS) {
            var cls = engine.host(name);
            if (cls != null) offerType(name,ANNOTATION);
        }
        if (index.size() == 0) standard().matching(site.prefix(), entry -> {
            if (entry.annotation()) offerType(entry.name(),ANNOTATION);
        });
    }

    private void caseConstants(Type selector) {
        if (selector == null || TypeEngine.primitive(selector.getName())) return;
        var type = engine.localType(selector);
        boolean enumSelector = false;
        for (var m : engine.members(type)) {
            if (m.kind() == ENUM_MEMBER) {
                add(m.name(),type.display(true),ENUM_MEMBER,m.name(),null,0,false);
                enumSelector = true;
            }
        }
        // Non-enum switches accept Java 21 type patterns in a case label.
        if (!enumSelector) types();
        add("null","",KEYWORD,"null",null,1,false);
    }

    private ClassIndex standard() { return ClassIndex.standard(); }

    private void typedIndex() {
        var source = index.size() == 0 ? standard() : index;
        int limit = site.prefix().isEmpty() ? EMPTY_TYPE_LIMIT : Integer.MAX_VALUE;
        if (limit <= choices.size()) return;
        source.matching(site.prefix(), entry -> {
            if (choices.size() >= limit) return;
            if (site.implementsType() && ((entry.flags() & 0x2000) != 0 || !isInterface(entry.flags()))) return;
            if (site.catchType() || site.throwsType()) {
                if (!throwable(entry.name())) return;
            }
            offerType(entry.name(),kind(entry.flags()));
        });
    }
    private boolean throwable(String name) {
        var type = engine.host(name);
        if (type != null) return Throwable.class.isAssignableFrom(type);
        var seen = new HashSet<String>();
        var current = name;
        while (current != null && seen.add(current)) {
            var decl = engine.declaration(current);
            if (decl == null) return true; // A project type outside this snapshot stays visible.
            if (!(decl.type() instanceof cn.langlang.javanter.ast.declaration.ClassDeclaration cls)
                    || cls.getSuperClass() == null) return false;
            current = cls.getSuperClass().getName();
            var host = engine.host(current);
            if (host != null) return Throwable.class.isAssignableFrom(host);
        }
        return false;
    }
    private boolean visible(Decl d) {
        return !isPrivate(d.type().getModifiers()) && (isPublic(d.type().getModifiers()) ||
                d.names().packageName().equals(names.packageName()));
    }
    private void packages(String path) {
        var source = index.size() == 0 ? standard() : index;
        source.packages(path, p -> add(p,"",PACKAGE,p,null,0,false));
        for (var e : source.inPackage(path)) add(e.simple(),path,kind(e.flags()),e.simple(),null,1,false);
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
        var declaration = engine.declaration(full);
        int rank = declaration != null || full.equals(imported) ? 1 : known ? 4 : pkg.equals("java.util") ? 5 :
                pkg.startsWith("java.") ? 6 : pkg.startsWith("android.") ? 7 : 8;
        add(name,pkg,kind,value,need,rank,false,null,null,"public",false,full,
                declaration == null ? null : declaration.type().getJavadoc());
    }
    private void offer(Member m,int rank) {
        if (!matches(m.label())) return;
        boolean call = m.isMethod() && !site.reference() && !site.importing();
        int next = site.end();
        while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
        call &= next == text.length() || text.charAt(next) != '(';
        add(m.label(),m.type().display(true),m.kind(),m.name()+(call ? "()" : ""),null,rank,call && m.arity()>0,
                m.type(),m.owner(),visibility(m.flags()),deprecated(m),declaration(m),m.javadoc());
    }
    private static String visibility(int flags) {
        if (isPublic(flags)) return "public";
        if (isProtected(flags)) return "protected";
        if (isPrivate(flags)) return "private";
        return "package";
    }
    private boolean deprecated(Member m) {
        var method = m.hostMethod();
        if (method != null) return method.isAnnotationPresent(Deprecated.class);
        var type = engine.host(m.owner());
        if (type == null || m.isMethod()) return false;
        try { return type.getField(m.name()).isAnnotationPresent(Deprecated.class); }
        catch (NoSuchFieldException | SecurityException e) { return false; }
    }
    private boolean matches(String name) { return matchScore(name) >= 0; }
    private int matchScore(String name) {
        var prefix = site.prefix();
        if (prefix.isEmpty()) return 0;
        if (name.startsWith(prefix)) return 0;
        if (name.regionMatches(true,0,prefix,0,prefix.length())) return 2;
        if (name.length() < prefix.length()) return -1;
        if (subsequence(name,prefix,true)) return 10;
        return subsequence(name,prefix,false) ? 20 : -1;
    }
    private static boolean subsequence(String name,String prefix,boolean capitalsOnly) {
        int at = 0;
        for (int i=0;i<prefix.length();i++) {
            char wanted = Character.toLowerCase(prefix.charAt(i));
            while (at < name.length() && Character.toLowerCase(name.charAt(at)) != wanted) {
                if (capitalsOnly && Character.isUpperCase(name.charAt(at))) return false;
                at++;
            }
            if (at == name.length()) return false;
            at++;
        }
        return true;
    }
    private void add(String label,String detail,Kind kind,String value,String need,int rank,boolean inside) {
        add(label,detail,kind,value,need,rank,inside,null,null,null,false,null,null);
    }
    private void add(String label,String detail,Kind kind,String value,String need,int rank,boolean inside,
                     TypeRef type,String ownerName,String visibility,boolean deprecated,String declaration,
                     String documentation) {
        int match = matchScore(label);
        if (match < 0 || label.contains("__jmini_cursor__")) return;
        boolean typeName = kind == CLASS || kind == INTERFACE || kind == ENUM || kind == ANNOTATION;
        String key = typeName ? detail+"."+label : label;
        if (choices.containsKey(key)) return;
        String header = need == null ? "" : (site.importAt()==0 ? "" : "\n")+"import "+need+";"+(site.importAt()==0 ? "\n" : "");
        int cursor = site.start()+value.length()-(inside ? 1 : 0)+header.length();
        Edit edit = new Edit(site.start(),site.end(),value,cursor,site.importAt(),header);
        int score = rank + match;
        var wanted = expected();
        if (wanted != null && type != null) {
            // A known expected type hides incompatible values; unknown types stay visible.
            if (!engine.assignable(type,wanted)) return;
            score -= 2;
        }
        choices.put(key,new Choice(label,detail,kind,edit,score,ownerName,visibility,deprecated,declaration,documentation));
    }
    private static String declaration(Member member) {
        var method = member.hostMethod();
        if (method != null) return method.toGenericString();
        return member.owner()+"."+member.label();
    }
    private TypeRef expected() {
        if (!expectedResolved) {
            expectedResolved = true;
            if (site.argument() >= 0 && site.call() != null) {
                expected = engine.parameterType(site.call(),site.argument());
            } else if (site.expected() != null) {
                var type = engine.typeRef(site.expected());
                if (type != null && !type.unknown()) expected = type;
            }
        }
        return expected;
    }
}
