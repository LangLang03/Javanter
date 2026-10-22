package cn.langlang.javanter.runtime.reflect;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;

/**
 * Reflection view of a script method/constructor parameter.
 *
 * <p>{@code java.lang.reflect.Parameter} is final, so script reflection exposes this
 * value object instead. Its public getters are reachable from scripts through the
 * normal reflection bridge.</p>
 */
public final class ScriptParameter {
    private final String name;
    private final int modifiers;
    private final Object type;
    private final Type parameterizedType;
    private final boolean varArgs;
    private final List<Object> annotations;
    private final Object declaringExecutable;

    public ScriptParameter(String name, int modifiers, Object type, Type parameterizedType,
                           boolean varArgs, List<Object> annotations,
                           Object declaringExecutable) {
        this.name = name;
        this.modifiers = modifiers;
        this.type = type;
        this.parameterizedType = parameterizedType;
        this.varArgs = varArgs;
        this.annotations = annotations != null ? annotations : Collections.emptyList();
        this.declaringExecutable = declaringExecutable;
    }

    public String getName() {
        return name;
    }

    public int getModifiers() {
        return modifiers;
    }

    /** Runtime class value: a {@link Class} or a script {@code ScriptClass}. */
    public Object getType() {
        return type;
    }

    public Type getParameterizedType() {
        return parameterizedType;
    }

    public boolean isVarArgs() {
        return varArgs;
    }

    public boolean isNamePresent() {
        return name != null;
    }

    /** Java reflection API shape: annotation array. */
    public Object[] getAnnotations() {
        return annotations.toArray();
    }

    public Object getDeclaringExecutable() {
        return declaringExecutable;
    }

    @Override
    public String toString() {
        return (type instanceof Class ? ((Class<?>) type).getSimpleName()
                : String.valueOf(type)) + " " + name;
    }
}
