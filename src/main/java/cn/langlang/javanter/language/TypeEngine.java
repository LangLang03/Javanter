package cn.langlang.javanter.language;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.ClassLoading;
import cn.langlang.javanter.language.LanguageService.HostSymbol;
import java.util.*;
import cn.langlang.javanter.lexer.Token;
import static cn.langlang.javanter.language.Symbols.*;
import static cn.langlang.javanter.language.TypeRef.*;
import static java.lang.reflect.Modifier.*;

/** One lexical environment. The same resolver serves analysis, cursor queries and reference binding. */
public final class TypeEngine {
    record Target(TypeRef type, boolean staticOnly) {}
    private final Symbols project;
    final Symbols active = new Symbols();
    final SourceTypes names;
    final String file, owner;
    final boolean inStatic;
    private final CompilationUnit unit;
    private final Map<String,Type> locals;
    private final Map<TypeRef,List<Member>> groups = new HashMap<>();
    private final Map<String,Class<?>> hosts = new HashMap<>();
    private List<Member> implicit;
    private final Map<String,TypeRef> lambdaLocals = new HashMap<>();
    private final Overloads calls = new Overloads(this);

    public TypeEngine(Symbols project, CompilationUnit unit, String file, String owner, boolean inStatic, Map<String,Type> locals) {
        this.project = project;
        this.unit = unit;
        this.file = file;
        this.owner = owner;
        this.inStatic = inStatic;
        this.locals = locals;
        names = new SourceTypes(unit);
        active.add(file,unit);
    }
    public void local(TypeDeclaration type) { active.add(file,names,type.getName(),type); }
    public Type inferred(Expression expression) {
        var t = infer(expression);
        return t == null || t.type.unknown() || t.type.equals(NULL) ? null : t.type.ast(expression.getToken());
    }
    public Type element(Expression expression) {
        var t = infer(expression);
        if (t == null) return null;
        if (t.type.dimensions()>0) return t.type.array(-1).ast(expression.getToken());
        var it = as(t.type,"java.lang.Iterable");
        return it == null || it.arguments().isEmpty() ? null : it.arguments().get(0).read().ast(expression.getToken());
    }
    Decl declaration(String name) {
        var d = active.find(name);
        if (d != null) return d;
        d = project.find(name);
        return d == null || d.file().equals(file) ? null : d;
    }
    Class<?> host(String name) {
        if (!hosts.containsKey(name)) hosts.put(name,ClassLoading.loadClassOrNull(name));
        return hosts.get(name);
    }
    static boolean primitive(String name) {
        return switch (name) {
            case "boolean","byte","short","char","int","long","float","double","void" -> true;
            default -> false;
        };
    }
    private boolean known(String name) { return declaration(name)!=null || host(name)!=null; }
    TypeRef lookup(String key) { return lookup(key,names,owner); }
    private TypeRef lookup(String key, SourceTypes context, String enclosing) {
        if (key.isEmpty() || key.equals("var") || primitive(key)) return of(key);
        if (enclosing != null) {
            if (declaration(enclosing+"."+key)!=null) return of(enclosing+"."+key);
            var decl = declaration(enclosing);
            if (decl!=null) for (var t:decl.type().getTypeParameters()) if (t.getName().equals(key)) return variable(key);
        }
        String q = context.resolve(key,this::known);
        if (declaration(q)!=null) return of(q);
        var cls = host(q);
        if (cls == null && !q.contains(".")) cls = ClassLoading.resolveCommonClass(q);
        return of(cls==null?q:cls.getName());
    }
    private TypeRef declared(String key, Decl d) { return lookup(key,d.names(),d.qualified()); }
    private Map<String,TypeRef> bindings(TypeRef ref) {
        var result = new LinkedHashMap<String,TypeRef>();
        var d = declaration(ref.name());
        int index = 0;
        if (d != null) {
            for (var p : d.type().getTypeParameters()) {
                TypeRef bound = p.getBounds().isEmpty()? OBJECT : source(p.getBounds().get(0), k -> declared(k,d));
                result.put(p.getName(), index<ref.arguments().size()?ref.arguments().get(index):bound);
                index++;
            }
        } else if (host(ref.name())!=null) {
            for (var p : host(ref.name()).getTypeParameters()) {
                result.put(p.getName(),index<ref.arguments().size()?ref.arguments().get(index):reflect(p.getBounds()[0]));
                index++;
            }
        }
        return result;
    }
    private List<TypeRef> parents(TypeRef ref) {
        var result = new ArrayList<TypeRef>();
        var bound = bindings(ref);
        var d = declaration(ref.name());
        if (d!=null) {
            for (var t:SourceTypes.parents(d.type())) result.add(source(t,k->declared(k,d)).substitute(bound));
            if (d.type() instanceof EnumDeclaration) result.add(of("java.lang.Enum").with(Collections.singletonList(ref)));
            result.add(OBJECT);
        } else {
            var c = host(ref.name());
            if (c!=null) {
                if (c.getGenericSuperclass()!=null) result.add(reflect(c.getGenericSuperclass()).substitute(bound));
                for (var p:c.getGenericInterfaces()) result.add(reflect(p).substitute(bound));
            }
        }
        return result;
    }
    /** Project a derived type onto the requested base, substituting at every inheritance edge. */
    TypeRef as(TypeRef ref, String name) {
        if (ref.name().equals(name)) return ref;
        if (name.equals(OBJECT.name()) && !primitive(ref.name())) return OBJECT;
        if (host(ref.name())!=null && host(name)!=null && !host(name).isAssignableFrom(host(ref.name()))) return null;
        var todo = new ArrayDeque<TypeRef>();
        var seen = new HashSet<String>();
        todo.add(ref);
        while (!todo.isEmpty()) {
            var item = todo.remove();
            if (item.name().equals(name)) return item;
            if (seen.add(item.name())) todo.addAll(parents(item));
        }
        return null;
    }
    List<Member> members(TypeRef ref) {
        ref = ref.read();
        var result = groups.get(ref);
        if (result!=null) return result;
        result = new ArrayList<>();
        groups.put(ref,result);
        if (ref.dimensions()>0) {
            result.add(Symbols.value("length",Kind.FIELD,of("int"),PUBLIC,ref.name(),null));
            result.addAll(Symbols.members(Object.class));
        } else collect(ref,result,new HashSet<>());
        return result;
    }
    private void collect(TypeRef ref,List<Member> result,Set<String> seen) {
        if (!seen.add(ref.name())) return;
        var d = declaration(ref.name());
        if (d==null) {
            var cls = host(ref.name());
            if (cls==null) return;
            var owners = new HashMap<String,Map<String,TypeRef>>();
            for (var m:Symbols.members(cls)) {
                var binding = owners.computeIfAbsent(m.owner(),key -> {
                    var base = as(ref,key);
                    return base == null ? Collections.emptyMap() : bindings(base);
                });
                result.add(m.bind(binding));
            }
            return;
        }
        var binding = bindings(ref);
        for (var m:Symbols.declared(d,k->declared(k,d))) {
            if (isPrivate(m.flags()) && !ref.name().equals(owner)) continue;
            if (!isPublic(m.flags()) && !d.names().packageName().equals(names.packageName()) &&
                    !(isProtected(m.flags()) && owner!=null && as(of(owner),ref.name())!=null)) continue;
            result.add(m.bind(binding));
        }
        for (var parent:parents(ref)) collect(parent,result,seen);
    }
    List<Member> implicit() {
        if (implicit!=null) return implicit;
        implicit = new ArrayList<>();
        if (owner!=null) for (var m:members(of(owner))) if (!inStatic || isStatic(m.flags())) implicit.add(m);
        for (var imp:unit.getImports()) if (imp.isStatic()) {
            for (var m:members(of(imp.ownerName()))) if (isStatic(m.flags()) &&
                    (imp.isAsterisk() || m.name().equals(imp.memberName()))) implicit.add(m);
        }
        for (var cls:new Class<?>[]{System.class,Math.class})
            for (var m:Symbols.members(cls)) if (isStatic(m.flags())) implicit.add(m);
        return implicit;
    }
    TypeRef localType(Type t) { return source(t,this::lookup); }
    Target resolve(String id) {
        if (id.isEmpty()) return null;
        if (lambdaLocals.containsKey(id)) return new Target(lambdaLocals.get(id),false);
        if (locals.containsKey(id)) return new Target(localType(locals.get(id)),false);
        for (var m:implicit()) if (!m.isMethod() && m.name().equals(id)) return value(m);
        var q = lookup(id);
        return known(q.name()) ? new Target(q,true) : null;
    }
    private Target value(Member m) {
        boolean cls = m.kind()==Kind.CLASS || m.kind()==Kind.INTERFACE || m.kind()==Kind.ENUM;
        return new Target(m.type().read(),cls);
    }
    TypeRef expression(Expression e) { var t = infer(e); return t==null ? UNKNOWN : t.type; }
    Target infer(Expression e) {
        if (e==null) return null;
        if (e instanceof IdentifierExpression id) return resolve(id.getName());
        if (e instanceof ThisExpression self && !inStatic && owner!=null)
            return new Target(self.getClassName()==null?of(owner):lookup(self.getClassName()),false);
        if (e instanceof SuperExpression && !inStatic && owner!=null) {
            var d = declaration(owner);
            if (d!=null && d.type() instanceof ClassDeclaration c && c.getSuperClass()!=null)
                return new Target(localType(c.getSuperClass()),false);
            return new Target(OBJECT,false);
        }
        if (e instanceof LiteralExpression literal) {
            Object v = literal.getValue();
            return new Target(v==null?NULL:Overloads.unbox(reflect(v.getClass())),false);
        }
        if (e instanceof ClassLiteralExpression c) return new Target(of("java.lang.Class").with(Collections.singletonList(Overloads.box(localType(c.getType())))),false);
        if (e instanceof NewObjectExpression n) return new Target(calls.construct(localType(n.getType()),n),false);
        if (e instanceof NewArrayExpression a) return new Target(localType(a.getElementType()).array(Math.max(1,a.getDimensions().size())),false);
        if (e instanceof CastExpression c) return new Target(localType(c.getType()),false);
        if (e instanceof ParenthesizedExpression p) return infer(p.getExpression());
        if (e instanceof ArrayAccessExpression a) {
            var array = expression(a.getArray());
            if (array.dimensions()>0) return new Target(array.array(-1).read(),false);
        }
        if (e instanceof FieldAccessExpression field) {
            var base = infer(field.getTarget());
            if (base!=null) {
                for (var m:members(base.type)) if (!m.isMethod() && m.name().equals(field.getFieldName()) &&
                        base.staticOnly==isStatic(m.flags())) return value(m);
            } else return resolve(dotted(field));
        }
        if (e instanceof MethodInvocationExpression call) {
            var selected = select(call);
            if (selected!=null) return new Target(selected.result().read(),false);
        }
        if (e instanceof UnaryExpression u) return infer(u.getOperand());
        if (e instanceof AssignmentExpression a) return infer(a.getTarget());
        if (e instanceof InstanceOfExpression) return new Target(of("boolean"),false);
        if (e instanceof TernaryExpression t) return new Target(calls.common(expression(t.getTrueExpression()),expression(t.getFalseExpression())),false);
        if (e instanceof BinaryExpression b) {
            var left = expression(b.getLeft()); var right = expression(b.getRight());
            var t = switch (b.getOperator()) {
                case AND,OR,EQ,NE,LT,GT,LE,GE -> of("boolean");
                case LSHIFT,RSHIFT,URSHIFT -> of(left.name().equals("long")?"long":"int");
                default -> Overloads.numeric(left,right);
            };
            return new Target(t,false);
        }
        return null;
    }
    TypeRef lambdaResult(LambdaExpression lambda,List<TypeRef> arguments) {
        var original = new HashMap<>(lambdaLocals);
        try {
            for (int i=0;i<arguments.size();i++) lambdaLocals.put(lambda.getParameters().get(i).getName(),arguments.get(i));
            if (lambda.getBody() instanceof Expression expr) return expression(expr);
            if (lambda.getBody() instanceof cn.langlang.javanter.ast.statement.BlockStatement block) {
                for (var s:block.getStatements()) if (s instanceof cn.langlang.javanter.ast.statement.ReturnStatement ret)
                    return expression(ret.getExpression());
            }
            return UNKNOWN;
        } finally {
            lambdaLocals.clear();
            lambdaLocals.putAll(original);
        }
    }
    public List<Type> lambdaParameters(MethodInvocationExpression call,int argument) {
        var match = select(call);
        if (match==null || argument>=match.params().size()) return Collections.emptyList();
        var sam = calls.functional(match.params().get(argument));
        return sam==null?Collections.emptyList():map(sam.params(),p -> p.variant(Variance.EXACT).ast(call.getToken()));
    }
    public CallBinding binding(MethodInvocationExpression call) {
        var match = select(call);
        if (match==null || match.method().token()==null) return null;
        var d = declaration(match.method().owner());
        if (d==null) return null;
        List<MethodDeclaration> methods;
        if (d.type() instanceof ClassDeclaration c) methods=c.getMethods();
        else if (d.type() instanceof EnumDeclaration e) methods=e.getMethods();
        else if (d.type() instanceof RecordDeclaration r) methods=r.getMethods();
        else if (d.type() instanceof InterfaceDeclaration i) methods=i.getMethods();
        else return null;
        for (var m:methods) if (m.getToken()==match.method().token()) return new CallBinding(d.qualified(),m);
        return null;
    }
    /** A binding is either a source token or a host declaration, never a spelling match. */
    public record Definition(Token token, HostSymbol host) {}
    private static final Definition UNRESOLVED = new Definition(null,null);
    public Definition typeDefinition(String name) {
        String qualified = lookup(name).name();
        var decl = declaration(qualified);
        if (decl!=null) return new Definition(decl.type().getToken(),null);
        var cls = host(qualified);
        return cls==null ? UNRESOLVED : new Definition(null,new HostSymbol(cls,null,null));
    }
    private Definition memberDefinition(Member member) {
        if (member.token()!=null) return new Definition(member.token(),null);
        var method = member.hostMethod();
        if (method!=null) return new Definition(null,new HostSymbol(method.getDeclaringClass(),null,method));
        if (member.isMethod()) return UNRESOLVED;
        if (value(member).staticOnly) return typeDefinition(member.type().name());
        Class<?> cls = host(member.owner());
        return cls==null ? UNRESOLVED : new Definition(null,new HostSymbol(cls,member.name(),null));
    }
    public Definition methodDefinition(MethodInvocationExpression call) {
        var selected = select(call);
        return selected==null ? UNRESOLVED : memberDefinition(selected.method());
    }
    public Token methodToken(MethodInvocationExpression call) { return methodDefinition(call).token(); }
    public Token definition(Expression receiver,String name) { return valueDefinition(receiver,name).token(); }
    public Definition valueDefinition(Expression receiver,String name) {
        var target = infer(receiver);
        if (receiver!=null && target==null) {
            String base = dotted(receiver);
            return base.isEmpty() ? UNRESOLVED : typeDefinition(base+"."+name);
        }
        if (target!=null && target.type.dimensions()>0 && name.equals("length")) return UNRESOLVED;
        for (var m:target==null?implicit():members(target.type)) {
            if (!m.isMethod() && m.name().equals(name) && (target==null || target.staticOnly==isStatic(m.flags())))
                return memberDefinition(m);
        }
        return target==null ? typeDefinition(name) : UNRESOLVED;
    }
    Overloads.Match select(MethodInvocationExpression call) {
        var target = infer(call.getTarget());
        if (target==null && call.getTarget()!=null) return null;
        return calls.select(target==null?implicit():members(target.type),target,call);
    }
    private static String dotted(Expression expression) {
        if (expression instanceof IdentifierExpression id) return id.getName();
        if (expression instanceof FieldAccessExpression f) {
            String base = dotted(f.getTarget());
            if (!base.isEmpty()) return base+"."+f.getFieldName();
        }
        return "";
    }
}
