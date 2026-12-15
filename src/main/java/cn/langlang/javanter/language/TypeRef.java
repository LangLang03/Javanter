package cn.langlang.javanter.language;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeArgument;
import cn.langlang.javanter.lexer.Token;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Function;

/** A source or reflected type before erasure. Variables are distinct from class names. */
record TypeRef(String name, List<TypeRef> arguments, int dimensions, Variance variance, boolean variable) {
    enum Variance { EXACT, EXTENDS, SUPER, ANY }
    static final TypeRef OBJECT = of("java.lang.Object"), UNKNOWN = of(""), NULL = of("null");
    static TypeRef of(String name) { return new TypeRef(name,Collections.emptyList(),0,Variance.EXACT,false); }
    static TypeRef variable(String name) { return new TypeRef(name,Collections.emptyList(),0,Variance.EXACT,true); }
    TypeRef with(List<TypeRef> args) { return new TypeRef(name,args,dimensions,variance,variable); }
    TypeRef array(int extra) { return new TypeRef(name,arguments,dimensions+extra,variance,variable); }
    TypeRef variant(Variance v) { return new TypeRef(name,arguments,dimensions,v,variable); }
    TypeRef read() { return variance == Variance.SUPER || variance == Variance.ANY ? OBJECT : variant(Variance.EXACT); }
    boolean unknown() { return name.isEmpty() || name.equals("var"); }
    String display(boolean simple) {
        if (variance == Variance.ANY) return "?";
        StringBuilder s = new StringBuilder();
        if (variance != Variance.EXACT) s.append(variance == Variance.SUPER ? "? super " : "? extends ");
        s.append(simple ? Symbols.simple(name) : name.replace('$','.'));
        if (!arguments.isEmpty()) {
            var join = new StringJoiner(", ","<",">");
            for (var a : arguments) join.add(a.display(simple));
            s.append(join);
        }
        for (int i=0;i<dimensions;i++) s.append("[]");
        return s.toString();
    }
    TypeRef substitute(Map<String,TypeRef> bindings) {
        if (variable) {
            TypeRef value = bindings.get(name);
            if (value == null) return this;
            return (variance == Variance.EXACT ? value : value.variant(variance)).array(dimensions);
        }
        return arguments.isEmpty() ? this : with(map(arguments, t -> t.substitute(bindings)));
    }
    static <A,B> List<B> map(Collection<A> items, Function<A,B> fn) {
        List<B> result = new ArrayList<>(items.size());
        for (A item : items) result.add(fn.apply(item));
        return result;
    }
    static TypeRef source(Type type, Function<String,TypeRef> lookup) {
        if (type == null) return UNKNOWN;
        TypeRef ref = lookup.apply(type.getName()).array(type.getArrayDimensions());
        if (!type.isParameterized()) return ref;
        return ref.with(map(type.getTypeArguments(), a -> argument(a,lookup)));
    }
    static TypeRef argument(TypeArgument a, Function<String,TypeRef> lookup) {
        if (a.getType()!=null) return source(a.getType(),lookup);
        if (a.getBoundType()==null) return OBJECT.variant(Variance.ANY);
        return source(a.getBoundType(),lookup).variant(a.getWildcardKind()==TypeArgument.WildcardKind.SUPER ? Variance.SUPER : Variance.EXTENDS);
    }
    static TypeRef reflect(java.lang.reflect.Type type) {
        if (type instanceof Class<?> cls) return cls.isArray() ? reflect(cls.getComponentType()).array(1) : of(cls.getName());
        if (type instanceof ParameterizedType p) return reflect(p.getRawType()).with(map(Arrays.asList(p.getActualTypeArguments()),TypeRef::reflect));
        if (type instanceof GenericArrayType array) return reflect(array.getGenericComponentType()).array(1);
        if (type instanceof TypeVariable<?> v) return variable(v.getName());
        if (type instanceof WildcardType w) {
            if (w.getLowerBounds().length>0) return reflect(w.getLowerBounds()[0]).variant(Variance.SUPER);
            return reflect(w.getUpperBounds()[0]).variant(w.getUpperBounds()[0]==Object.class ? Variance.ANY : Variance.EXTENDS);
        }
        return UNKNOWN;
    }
    Type ast(Token token) {
        List<TypeArgument> args = new ArrayList<>();
        for (var arg : arguments) {
            var kind = switch (arg.variance) {
                case ANY -> TypeArgument.WildcardKind.UNBOUNDED;
                case EXTENDS -> TypeArgument.WildcardKind.EXTENDS;
                case SUPER -> TypeArgument.WildcardKind.SUPER;
                case EXACT -> TypeArgument.WildcardKind.NONE;
            };
            boolean exact = arg.variance == Variance.EXACT;
            args.add(new TypeArgument(token, exact ? arg.ast(token) : null,kind,
                    exact || arg.variance == Variance.ANY ? null : arg.ast(token),null));
        }
        return new Type(token,name,args,dimensions,null);
    }
}
