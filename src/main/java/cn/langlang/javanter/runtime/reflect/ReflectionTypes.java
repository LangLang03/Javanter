package cn.langlang.javanter.runtime.reflect;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeArgument;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.runtime.model.TypeMatcher;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Maps script declaration types to {@link java.lang.reflect.Type} values.
 *
 * <p>Script classes already represent class values; making {@link ScriptClass}
 * implement the marker interface {@code java.lang.reflect.Type} lets generic metadata
 * be exposed through the standard reflection interfaces without inventing a parallel
 * type hierarchy.</p>
 */
public final class ReflectionTypes {
    private ReflectionTypes() {}

    /** Converts an AST type to a reflection {@code Type} value. */
    public static java.lang.reflect.Type valueOf(Type astType, ScriptClass declaringClass,
                                                 ScriptMethod declaringMethod) {
        if (astType == null) {
            return null;
        }
        String name = astType.getName();
        int dimensions = astType.getArrayDimensions();

        if (dimensions > 0) {
            Type componentAst = new Type(astType.getToken(), name, astType.getTypeArguments(),
                    dimensions - 1, astType.getAnnotations());
            java.lang.reflect.Type component = valueOf(componentAst, declaringClass, declaringMethod);
            if (component instanceof Class) {
                Class<?> componentClass = (Class<?>) component;
                return java.lang.reflect.Array.newInstance(componentClass, 0).getClass();
            }
            return new GenericArrayTypeValue(component);
        }

        if (isTypeVariable(name, declaringClass, declaringMethod)) {
            List<java.lang.reflect.Type> bounds = new ArrayList<>();
            TypeParameter parameter = findTypeParameter(name, declaringClass, declaringMethod);
            if (parameter != null) {
                for (Type bound : parameter.getBounds()) {
                    bounds.add(valueOf(bound, declaringClass, declaringMethod));
                }
            }
            return new TypeVariableValue(name, bounds);
        }

        Object rawValue = resolveClassValue(name);
        java.lang.reflect.Type rawType = rawValue instanceof java.lang.reflect.Type
                ? (java.lang.reflect.Type) rawValue : new NamedTypeValue(name);

        if (astType.getTypeArguments().isEmpty()) {
            return rawType;
        }

        List<java.lang.reflect.Type> arguments = new ArrayList<>();
        for (TypeArgument argument : astType.getTypeArguments()) {
            arguments.add(typeArgumentValueOf(argument, declaringClass, declaringMethod));
        }
        return new ParameterizedTypeValue(rawType, arguments);
    }

    public static List<java.lang.reflect.Type> valuesOf(List<Type> types, ScriptClass declaringClass,
                                                        ScriptMethod declaringMethod) {
        List<java.lang.reflect.Type> values = new ArrayList<>();
        if (types == null) {
            return values;
        }
        for (Type type : types) {
            values.add(valueOf(type, declaringClass, declaringMethod));
        }
        return values;
    }

    private static java.lang.reflect.Type typeArgumentValueOf(TypeArgument argument,
                                                              ScriptClass declaringClass,
                                                              ScriptMethod declaringMethod) {
        if (argument == null) {
            return new NamedTypeValue("?");
        }
        TypeArgument.WildcardKind kind = argument.getWildcardKind();
        if (kind == TypeArgument.WildcardKind.UNBOUNDED) {
            return new WildcardTypeValue(Collections.emptyList(), Collections.emptyList());
        }
        if (kind == TypeArgument.WildcardKind.EXTENDS) {
            return new WildcardTypeValue(Collections.singletonList(
                    valueOf(argument.getBoundType(), declaringClass, declaringMethod)),
                    Collections.emptyList());
        }
        if (kind == TypeArgument.WildcardKind.SUPER) {
            return new WildcardTypeValue(Collections.emptyList(), Collections.singletonList(
                    valueOf(argument.getBoundType(), declaringClass, declaringMethod)));
        }
        return valueOf(argument.getType(), declaringClass, declaringMethod);
    }

    private static boolean isTypeVariable(String name, ScriptClass declaringClass,
                                          ScriptMethod declaringMethod) {
        return findTypeParameter(name, declaringClass, declaringMethod) != null;
    }

    private static TypeParameter findTypeParameter(String name, ScriptClass declaringClass,
                                                   ScriptMethod declaringMethod) {
        if (declaringMethod != null) {
            for (TypeParameter parameter : declaringMethod.getTypeParameters()) {
                if (parameter.getName().equals(name)) {
                    return parameter;
                }
            }
        }
        for (ScriptClass current = declaringClass; current != null;
             current = current.getEnclosingClass()) {
            for (TypeParameter parameter : current.getTypeParameters()) {
                if (parameter.getName().equals(name)) {
                    return parameter;
                }
            }
        }
        return null;
    }

    private static Object resolveClassValue(String name) {
        if (name == null) {
            return null;
        }
        Class<?> primitive = cn.langlang.javanter.runtime.TypeConstants.getPrimitiveClass(name);
        if (primitive != null) {
            return primitive;
        }
        Class<?> hostClass = TypeMatcher.resolveHostClass(name);
        return hostClass;
    }

    // ---------------- reflection Type implementations ----------------

    /** A named type that has no host class (e.g. a script class name). */
    public static final class NamedTypeValue implements java.lang.reflect.Type {
        private final String name;

        public NamedTypeValue(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        @Override
        public String getTypeName() {
            return name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static final class ParameterizedTypeValue implements ParameterizedType {
        private final java.lang.reflect.Type rawType;
        private final List<java.lang.reflect.Type> arguments;

        public ParameterizedTypeValue(java.lang.reflect.Type rawType,
                                      List<java.lang.reflect.Type> arguments) {
            this.rawType = rawType;
            this.arguments = arguments != null ? arguments : Collections.emptyList();
        }

        @Override
        public java.lang.reflect.Type[] getActualTypeArguments() {
            return arguments.toArray(new java.lang.reflect.Type[0]);
        }

        @Override
        public java.lang.reflect.Type getRawType() {
            return rawType;
        }

        @Override
        public java.lang.reflect.Type getOwnerType() {
            return null;
        }

        @Override
        public String getTypeName() {
            StringBuilder sb = new StringBuilder(typeNameOf(rawType));
            if (!arguments.isEmpty()) {
                sb.append("<");
                for (int i = 0; i < arguments.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(typeNameOf(arguments.get(i)));
                }
                sb.append(">");
            }
            return sb.toString();
        }

        @Override
        public String toString() {
            return getTypeName();
        }
    }

    public static final class TypeVariableValue implements TypeVariable<GenericDeclaration> {
        private final String name;
        private final List<java.lang.reflect.Type> bounds;

        public TypeVariableValue(String name, List<java.lang.reflect.Type> bounds) {
            this.name = name;
            this.bounds = bounds == null || bounds.isEmpty()
                    ? Collections.singletonList(Object.class) : bounds;
        }

        @Override
        public java.lang.reflect.Type[] getBounds() {
            return bounds.toArray(new java.lang.reflect.Type[0]);
        }

        @Override
        public GenericDeclaration getGenericDeclaration() {
            return null;
        }

        @Override
        public java.lang.reflect.AnnotatedType[] getAnnotatedBounds() {
            return new java.lang.reflect.AnnotatedType[0];
        }

        @Override
        public java.lang.annotation.Annotation[] getAnnotations() {
            return new java.lang.annotation.Annotation[0];
        }

        @Override
        public java.lang.annotation.Annotation[] getDeclaredAnnotations() {
            return new java.lang.annotation.Annotation[0];
        }

        @Override
        public <A extends java.lang.annotation.Annotation> A getAnnotation(Class<A> type) {
            return null;
        }

        @Override
        public boolean isAnnotationPresent(Class<? extends java.lang.annotation.Annotation> type) {
            return false;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getTypeName() {
            return name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static final class WildcardTypeValue implements WildcardType {
        private final List<java.lang.reflect.Type> upperBounds;
        private final List<java.lang.reflect.Type> lowerBounds;

        public WildcardTypeValue(List<java.lang.reflect.Type> upperBounds,
                                 List<java.lang.reflect.Type> lowerBounds) {
            this.upperBounds = upperBounds == null ? Collections.emptyList() : upperBounds;
            this.lowerBounds = lowerBounds == null ? Collections.emptyList() : lowerBounds;
        }

        @Override
        public java.lang.reflect.Type[] getUpperBounds() {
            return upperBounds.toArray(new java.lang.reflect.Type[0]);
        }

        @Override
        public java.lang.reflect.Type[] getLowerBounds() {
            return lowerBounds.toArray(new java.lang.reflect.Type[0]);
        }

        @Override
        public String getTypeName() {
            if (!upperBounds.isEmpty()) {
                return "? extends " + typeNameOf(upperBounds.get(0));
            }
            if (!lowerBounds.isEmpty()) {
                return "? super " + typeNameOf(lowerBounds.get(0));
            }
            return "?";
        }

        @Override
        public String toString() {
            return getTypeName();
        }
    }

    public static final class GenericArrayTypeValue implements GenericArrayType {
        private final java.lang.reflect.Type componentType;

        public GenericArrayTypeValue(java.lang.reflect.Type componentType) {
            this.componentType = componentType;
        }

        @Override
        public java.lang.reflect.Type getGenericComponentType() {
            return componentType;
        }

        @Override
        public String getTypeName() {
            return typeNameOf(componentType) + "[]";
        }

        @Override
        public String toString() {
            return getTypeName();
        }
    }

    public static String typeNameOf(java.lang.reflect.Type type) {
        if (type instanceof Class) {
            return ((Class<?>) type).getTypeName();
        }
        if (type instanceof ScriptClass) {
            return ((ScriptClass) type).getName();
        }
        if (type instanceof NamedTypeValue) {
            return ((NamedTypeValue) type).getName();
        }
        if (type instanceof ParameterizedType) {
            return ((ParameterizedType) type).getTypeName();
        }
        if (type instanceof TypeVariable) {
            return ((TypeVariable<?>) type).getName();
        }
        if (type instanceof WildcardType) {
            return ((WildcardType) type).getTypeName();
        }
        if (type instanceof GenericArrayType) {
            return ((GenericArrayType) type).getTypeName();
        }
        return String.valueOf(type);
    }
}
