package cn.langlang.javanter.language;

import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.language.Symbols.Member;
import java.util.*;
import static cn.langlang.javanter.language.TypeRef.*;
import static cn.langlang.javanter.language.TypeEngine.primitive;
import static java.lang.reflect.Modifier.isStatic;

/** Strict invocation, loose invocation and finally variable arity. Never select by declaration order. */
final class Overloads {
    private static final List<String> PRIMITIVES = Arrays.asList("byte","short","char","int","long","float","double","boolean");
    private static final List<String> BOXES = Arrays.asList("java.lang.Byte","java.lang.Short","java.lang.Character","java.lang.Integer",
            "java.lang.Long","java.lang.Float","java.lang.Double","java.lang.Boolean");
    private final TypeEngine engine;
    Overloads(TypeEngine engine) { this.engine = engine; }
    record Match(Member method, TypeRef result, List<TypeRef> params) {}
    static TypeRef box(TypeRef t) {
        int i = PRIMITIVES.indexOf(t.name());
        return i<0 || t.dimensions()!=0 ? t : of(BOXES.get(i));
    }
    static TypeRef unbox(TypeRef t) {
        int i = BOXES.indexOf(t.name());
        return i<0 || t.dimensions()!=0 ? t : of(PRIMITIVES.get(i));
    }
    static TypeRef numeric(TypeRef a,TypeRef b) {
        if (a.name().equals("java.lang.String") || b.name().equals("java.lang.String")) return of("java.lang.String");
        int i = Math.max(PRIMITIVES.indexOf(unbox(a).name()),PRIMITIVES.indexOf(unbox(b).name()));
        return i<0 ? UNKNOWN : of(PRIMITIVES.get(Math.max(3,i)));
    }
    static boolean widens(String from,String to) {
        if (from.equals(to)) return true;
        int a = PRIMITIVES.indexOf(from), b = PRIMITIVES.indexOf(to);
        return a>=0 && b>a && b!=2 && b<7;
    }
    boolean accepts(TypeRef param, TypeRef arg, boolean loose) {
        if (arg.unknown() || param.unknown() || param.equals(arg)) return true;
        if (arg.equals(NULL)) return param.dimensions()>0 || !primitive(param.name());
        if (param.variance()==Variance.SUPER) return accepts(param.variant(Variance.EXACT),arg,loose);
        if (param.variance()!=Variance.EXACT) return false;
        if (arg.dimensions()>0 || param.dimensions()>0) {
            if (param.dimensions()==0) return param.equals(OBJECT) || param.name().equals("java.lang.Cloneable") || param.name().equals("java.io.Serializable");
            if (arg.dimensions()==0) return false;
            if (arg.dimensions()==1 && (primitive(arg.name()) || primitive(param.name()))) return param.equals(arg);
            return accepts(param.array(-1),arg.array(-1),false);
        }
        if (primitive(param.name())) return widens((loose ? unbox(arg):arg).name(),param.name());
        if (primitive(arg.name())) return loose && !arg.equals(box(arg)) && accepts(param,box(arg),false);
        if (param.variable()) return true;
        var base = engine.as(arg,param.name());
        if (base==null) return false;
        if (base.arguments().isEmpty() || param.arguments().isEmpty()) return true;
        if (base.arguments().size()!=param.arguments().size()) return false;
        for (int i=0;i<base.arguments().size();i++) {
            var expected = param.arguments().get(i); var actual = base.arguments().get(i);
            if (expected.equals(actual) || expected.variance()==Variance.ANY) continue;
            if (expected.variance()==Variance.EXTENDS && accepts(expected.read(),actual.read(),false)) continue;
            if (expected.variance()==Variance.SUPER && accepts(actual.variant(Variance.EXACT),expected.variant(Variance.EXACT),false)) continue;
            return false;
        }
        return true;
    }
    TypeRef common(TypeRef a,TypeRef b) {
        if (a.equals(NULL) || a.unknown()) return b;
        if (b.equals(NULL) || b.unknown()) return a;
        if (accepts(a,b,false)) return a;
        if (accepts(b,a,false)) return b;
        if (primitive(a.name()) && primitive(b.name())) return numeric(a,b);
        var c = engine.host(box(a).name());
        while (c!=null) {
            if (accepts(reflect(c),box(b),false)) return reflect(c);
            c = c.getSuperclass();
        }
        return OBJECT;
    }
    private void constrain(TypeRef p, TypeRef a, Map<String,TypeRef> bindings) {
        if (a.unknown() || a.equals(NULL) || p.dimensions()>a.dimensions()) return;
        if (p.variable()) {
            var bound = box(a.array(-p.dimensions()).read());
            bindings.merge(p.name(),bound,this::common);
        } else if (!p.arguments().isEmpty()) {
            var base = engine.as(a,p.name());
            if (base!=null) for (int i=0;i<Math.min(p.arguments().size(),base.arguments().size());i++)
                constrain(p.arguments().get(i),base.arguments().get(i),bindings);
        }
    }
    TypeRef construct(TypeRef t,NewObjectExpression n) {
        if (!t.arguments().isEmpty() || n.getArguments().isEmpty()) return t;
        var d = engine.declaration(t.name());
        List<String> variables = new ArrayList<>();
        List<List<TypeRef>> ctors = new ArrayList<>();
        if (d!=null) {
            for (var v:d.type().getTypeParameters()) variables.add(v.getName());
            if (d.type() instanceof cn.langlang.javanter.ast.declaration.ClassDeclaration c)
                for (var ctor:c.getConstructors()) ctors.add(map(ctor.getParameters(),p -> source(p.getType(),
                        key -> variables.contains(key)?variable(key):engine.lookup(key))));
            if (d.type() instanceof cn.langlang.javanter.ast.declaration.RecordDeclaration r)
                ctors.add(map(r.getComponents(),p -> source(p.getType(),key -> variables.contains(key)?variable(key):engine.lookup(key))));
        } else if (engine.host(t.name())!=null) {
            var cls = engine.host(t.name());
            for (var v:cls.getTypeParameters()) variables.add(v.getName());
            if (!variables.isEmpty()) for (var ctor:cls.getConstructors())
                ctors.add(map(Arrays.asList(ctor.getGenericParameterTypes()),TypeRef::reflect));
        }
        if (variables.isEmpty()) return t;
        for (var params:ctors) if (params.size()==n.getArguments().size()) {
            var env = new HashMap<String,TypeRef>();
            for (int i=0;i<params.size();i++) constrain(params.get(i),engine.expression(n.getArguments().get(i)),env);
            if (!env.isEmpty()) return t.with(map(variables,v->env.getOrDefault(v,OBJECT)));
        }
        return t;
    }
    /** Any candidate in any invocation phase, used to keep ambiguity separate from mismatch. */
    boolean anyViable(List<Member> methods,TypeEngine.Target target,MethodInvocationExpression call) {
        var args = map(call.getArguments(),engine::expression);
        for (int phase=0;phase<3;phase++) {
            for (var method : methods) {
                if (!method.isMethod() || !method.name().equals(call.getMethodName())) continue;
                if (target!=null && target.staticOnly()!=isStatic(method.flags())) continue;
                if (phase==2 ? !method.varargs() || args.size()<method.arity()-1 : args.size()!=method.arity()) continue;
                if (match(method,args,call,phase)!=null) return true;
            }
        }
        return false;
    }
    Match select(List<Member> methods, TypeEngine.Target target,MethodInvocationExpression call) {
        var args = map(call.getArguments(),engine::expression);
        for (int phase=0;phase<3;phase++) {
            List<Match> viable = new ArrayList<>();
            for (var m:methods) {
                if (!m.isMethod() || !m.name().equals(call.getMethodName()) ||
                        target!=null && target.staticOnly()!=isStatic(m.flags())) continue;
                if (phase==2 ? !m.varargs() || args.size()<m.arity()-1 : args.size()!=m.arity()) continue;
                Match candidate = match(m,args,call,phase);
                if (candidate!=null && viable.stream().noneMatch(other -> other.params.equals(candidate.params) &&
                        other.method.params().equals(candidate.method.params()))) viable.add(candidate);
            }
            if (viable.isEmpty()) continue;
            var winners = new ArrayList<>(viable);
            winners.removeIf(x -> viable.stream().anyMatch(y -> x!=y && moreSpecific(y,x)));
            return winners.size()==1 ? winners.get(0) : null;
        }
        return null;
    }
    private boolean moreSpecific(Match a,Match b) {
        if (a.params.equals(b.params)) return a.method.bounds().isEmpty() && !b.method.bounds().isEmpty();
        for (int i=0;i<a.params.size();i++) if (!accepts(b.params.get(i),a.params.get(i),false)) return false;
        return true;
    }
    Member functional(TypeRef target) {
        Member single = null;
        for (var method:engine.members(target)) {
            if (!method.isMethod() || isStatic(method.flags()) || method.owner().equals("java.lang.Object")) continue;
            if (!java.lang.reflect.Modifier.isAbstract(method.flags()) && engine.declaration(method.owner())==null) continue;
            if (single!=null && !single.label().equals(method.label())) return null;
            single = method;
        }
        return single;
    }
    private TypeRef referenceResult(MethodReferenceExpression reference,List<TypeRef> args) {
        var receiver = engine.infer(reference.getTarget());
        if (receiver==null) return UNKNOWN;
        if (reference.getMethodName().equals("new")) return receiver.type();
        TypeRef result = null;
        for (var method:engine.members(receiver.type())) {
            if (!method.isMethod() || !method.name().equals(reference.getMethodName())) continue;
            int skip = receiver.staticOnly() && !isStatic(method.flags()) ? 1 : 0;
            if (method.arity()+skip!=args.size() || skip==1 && !accepts(receiver.type(),args.get(0),true)) continue;
            boolean fits = true;
            for (int i=0;i<method.arity();i++) if (!accepts(method.params().get(i),args.get(i+skip),true)) fits=false;
            if (!fits) continue;
            if (result!=null && !result.equals(method.type())) return UNKNOWN;
            result = method.type();
        }
        return result==null?UNKNOWN:result;
    }
    private Match match(Member m,List<TypeRef> args,MethodInvocationExpression call,int phase) {
        var bindings = new LinkedHashMap<String,TypeRef>();
        var params = new ArrayList<TypeRef>();
        boolean explicit = !call.getTypeArguments().isEmpty();
        if (explicit) {
            if (call.getTypeArguments().size()!=m.bounds().size()) return null;
            int i=0;
            for (String key:m.bounds().keySet()) bindings.put(key,argument(call.getTypeArguments().get(i++),engine::lookup));
        }
        for (int i=0;i<args.size();i++) {
            var p = phase==2 && i>=m.arity()-1 ? m.params().get(m.arity()-1).array(-1) : m.params().get(i);
            params.add(p);
            if (!explicit && !m.bounds().isEmpty()) constrain(p,args.get(i),bindings);
        }
        for (int i=0;i<params.size();i++) {
            var expression = call.getArguments().get(i);
            if (!(expression instanceof LambdaExpression || expression instanceof MethodReferenceExpression)) continue;
            var sam = functional(params.get(i).substitute(bindings));
            if (sam==null) return null;
            var input = map(sam.params(),p -> p.variant(Variance.EXACT));
            TypeRef result;
            if (expression instanceof LambdaExpression lambda) {
                if (input.size()!=lambda.getParameters().size()) return null;
                result = engine.lambdaResult(lambda,input);
            } else result = referenceResult((MethodReferenceExpression)expression,input);
            if (!explicit && !m.bounds().isEmpty()) constrain(sam.type(),result,bindings);
        }
        for (var e:m.bounds().entrySet()) {
            var value = bindings.computeIfAbsent(e.getKey(),k -> e.getValue().isEmpty()?OBJECT:e.getValue().get(0).substitute(bindings));
            for (var bound:e.getValue()) if (!accepts(bound.substitute(bindings),value,false)) return null;
        }
        for (int i=0;i<params.size();i++) {
            var param = params.get(i).substitute(bindings);
            if (!accepts(param,args.get(i),phase>0)) return null;
            params.set(i,param);
        }
        return new Match(m,m.type().substitute(bindings),params);
    }
}
