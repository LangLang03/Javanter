package cn.langlang.javanter.language;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.misc.CompilationUnit;
import cn.langlang.javanter.ast.misc.SourceTypes;
import cn.langlang.javanter.lexer.Token;
import java.util.*;
import java.util.function.Function;
import static cn.langlang.javanter.language.Symbols.Kind.*;
import static cn.langlang.javanter.language.TypeRef.*;
import static java.lang.reflect.Modifier.*;

/** Project declarations plus a bounded, loader-sensitive cache of unbound host signatures. */
public final class Symbols {
    public enum Kind { CLASS, INTERFACE, ENUM, ANNOTATION, ENUM_MEMBER, FIELD, CONSTANT, METHOD, VARIABLE, TYPE_PARAMETER, PACKAGE, KEYWORD }
    record Member(String name, Kind kind, TypeRef type, List<TypeRef> params, boolean varargs, int flags,
                  Map<String,List<TypeRef>> bounds, String owner, Token token,
                  java.lang.reflect.Method hostMethod, String javadoc) {
        Member(String name, Kind kind, TypeRef type, List<TypeRef> params, boolean varargs, int flags,
               Map<String,List<TypeRef>> bounds, String owner, Token token) {
            this(name,kind,type,params,varargs,flags,bounds,owner,token,null,null);
        }
        Member(String name, Kind kind, TypeRef type, List<TypeRef> params, boolean varargs, int flags,
               Map<String,List<TypeRef>> bounds, String owner, Token token,
               java.lang.reflect.Method hostMethod) {
            this(name,kind,type,params,varargs,flags,bounds,owner,token,hostMethod,null);
        }
        boolean isMethod() { return kind == METHOD; }
        int arity() { return params.size(); }
        String label() {
            if (!isMethod()) return name;
            var text = new StringJoiner(", ",name+"(",")");
            for (int i=0; i<params.size(); i++) {
                var p = params.get(i);
                text.add(varargs && i+1==params.size() ? p.array(-1).display(true)+"..." : p.display(true));
            }
            return text.toString();
        }
        Member bind(Map<String,TypeRef> bindings) {
            if (bindings.isEmpty()) return this;
            var values = new HashMap<>(bindings);
            bounds.keySet().forEach(values::remove);
            var limits = new LinkedHashMap<String,List<TypeRef>>();
            bounds.forEach((k,v) -> limits.put(k,map(v,b -> b.substitute(values))));
            return new Member(name,kind,type.substitute(values),map(params,p -> p.substitute(values)),varargs,
                    flags,limits,owner,token,hostMethod,javadoc);
        }
    }
    record Decl(String file, SourceTypes names, String qualified, TypeDeclaration type) {
        Kind kind() {
            if (type instanceof AnnotationDeclaration) return Kind.ANNOTATION;
            if (type instanceof EnumDeclaration) return ENUM;
            return type instanceof InterfaceDeclaration ? Kind.INTERFACE : CLASS;
        }
    }
    private final Map<String,Decl> types = new LinkedHashMap<>();
    public void add(String file, CompilationUnit unit) {
        var names = new SourceTypes(unit);
        for (var type : unit.getTypeDeclarations()) add(file,names,names.qualify(type.getName()),type);
    }
    void add(String file, SourceTypes names, String name, TypeDeclaration type) {
        types.putIfAbsent(name,new Decl(file,names,name,type));
        for (var child : SourceTypes.nested(type)) add(file,names,name+"."+child.getName(),child);
    }
    Collection<Decl> all() { return types.values(); }
    public Token typeToken(String name) {
        var d = find(name);
        return d==null ? null : d.type().getToken();
    }
    Decl find(String name) { return types.get(name); }
    static Kind kind(int flags) {
        if ((flags & 0x2000) != 0) return Kind.ANNOTATION;
        if (isInterface(flags)) return Kind.INTERFACE;
        return (flags & 0x4000) != 0 ? ENUM : CLASS;
    }
    static String simple(String name) { return name.substring(Math.max(name.lastIndexOf('.'),name.lastIndexOf('$'))+1); }
    static Member value(String name,Kind kind,TypeRef type,int flags,String owner,Token token) {
        return value(name,kind,type,flags,owner,token,null);
    }
    static Member value(String name,Kind kind,TypeRef type,int flags,String owner,Token token,String javadoc) {
        if (kind == FIELD && isStatic(flags) && isFinal(flags) && type.dimensions()==0 &&
                (type.name().equals("java.lang.String") || TypeEngine.primitive(type.name()))) kind = CONSTANT;
        return new Member(name,kind,type,Collections.emptyList(),false,flags,Collections.emptyMap(),owner,token,null,javadoc);
    }
    static List<Member> declared(Decl decl, Function<String,TypeRef> lookup) {
        var result = new ArrayList<Member>();
        var node = decl.type;
        String owner = decl.qualified;
        List<FieldDeclaration> fields = Collections.emptyList();
        List<MethodDeclaration> methods = Collections.emptyList();
        if (node instanceof ClassDeclaration c) { fields = c.getFields(); methods = c.getMethods(); }
        if (node instanceof InterfaceDeclaration i) { fields = i.getConstants(); methods = i.getMethods(); }
        if (node instanceof RecordDeclaration r) {
            fields = r.getStaticFields(); methods = r.getMethods();
            for (var c : r.getComponents()) {
                var t = source(c.getType(),lookup);
                result.add(value(c.getName(),FIELD,t,PRIVATE | FINAL,owner,null,c.getJavadoc()));
                result.add(new Member(c.getName(),METHOD,t,Collections.emptyList(),false,PUBLIC,
                        Collections.emptyMap(),owner,null,null,c.getJavadoc()));
            }
        }
        if (node instanceof EnumDeclaration e) {
            fields = e.getFields(); methods = e.getMethods();
            for (var c : e.getConstants())
                result.add(value(c.getName(),ENUM_MEMBER,of(owner),PUBLIC | STATIC,owner,c.getToken(),c.getJavadoc()));
            result.add(value("values",METHOD,of(owner).array(1),PUBLIC | STATIC,owner,null));
            result.add(new Member("valueOf",METHOD,of(owner),Collections.singletonList(of("java.lang.String")),false,
                    PUBLIC | STATIC,Collections.emptyMap(),owner,null));
        }
        for (var f : fields) {
            int flags = f.getModifiers();
            if (node instanceof InterfaceDeclaration) flags |= PUBLIC | STATIC | FINAL;
            result.add(value(f.getName(),FIELD,source(f.getType(),lookup),flags,owner,f.getToken(),f.getJavadoc()));
        }
        for (var m : methods) {
            int flags = m.getModifiers();
            if (node instanceof InterfaceDeclaration && !isPrivate(flags)) flags |= PUBLIC;
            var bounds = new LinkedHashMap<String,List<TypeRef>>();
            for (var t : m.getTypeParameters()) bounds.put(t.getName(),Collections.emptyList());
            Function<String,TypeRef> resolve = key -> bounds.containsKey(key) ? variable(key) : lookup.apply(key);
            for (var t : m.getTypeParameters()) bounds.put(t.getName(),map(t.getBounds(),b -> source(b,resolve)));
            result.add(new Member(m.getName(),METHOD,source(m.getReturnType(),resolve),
                    map(m.getParameters(),p -> source(p.getType(),resolve).array(p.isVarArgs()?1:0)),m.isVarArgs(),flags,bounds,owner,m.getToken(),null,m.getJavadoc()));
        }
        for (var child : SourceTypes.nested(node)) {
            String name = owner+"."+child.getName();
            int flags = child.getModifiers() | STATIC;
            if (node instanceof InterfaceDeclaration) flags |= PUBLIC;
            result.add(value(child.getName(),new Decl(decl.file,decl.names,name,child).kind(),of(name),flags,owner,null,child.getJavadoc()));
        }
        return result;
    }
    private static final Map<Class<?>,List<Member>> cache = new LinkedHashMap<>(48,0.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Class<?>,List<Member>> e) { return size() > 48; }
    };
    static synchronized List<Member> members(Class<?> cls) {
        var cached = cache.get(cls);
        if (cached != null) return cached;
        var result = new ArrayList<Member>();
        try {
            for (var f : cls.getFields()) if (!f.isSynthetic()) {
                result.add(value(f.getName(),f.isEnumConstant()?ENUM_MEMBER:FIELD,reflect(f.getGenericType()),
                        f.getModifiers(),f.getDeclaringClass().getName(),null));
            }
            for (var m : cls.getMethods()) if (!m.isBridge() && !m.isSynthetic()) {
                var bounds = new LinkedHashMap<String,List<TypeRef>>();
                for (var p : m.getTypeParameters()) bounds.put(p.getName(),map(Arrays.asList(p.getBounds()),TypeRef::reflect));
                result.add(new Member(m.getName(),METHOD,reflect(m.getGenericReturnType()),
                        map(Arrays.asList(m.getGenericParameterTypes()),TypeRef::reflect),m.isVarArgs(),m.getModifiers(),
                        bounds,m.getDeclaringClass().getName(),null,m));
            }
            for (var nested : cls.getClasses()) if (!nested.isSynthetic()) result.add(value(nested.getSimpleName(),
                    kind(nested.getModifiers()),of(nested.getName()),STATIC | PUBLIC,cls.getName(),null));
        } catch (LinkageError | SecurityException | TypeNotPresentException ignored) { /* optional platform dependency */ }
        cache.put(cls,result);
        return result;
    }
}
