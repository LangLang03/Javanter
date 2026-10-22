package cn.langlang.javanter.runtime.reflect;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;

/**
 * Reflection view of a record component ({@code Class.getRecordComponents()}).
 *
 * <p>{@code java.lang.reflect.RecordComponent} is final, so this value object is
 * exposed instead.</p>
 */
public final class ScriptRecordComponentValue {
    private final String name;
    private final Object type;
    private final Type genericType;
    private final Object accessor;
    private final Object declaringRecord;
    private final List<Object> annotations;

    public ScriptRecordComponentValue(String name, Object type, Type genericType, Object accessor,
                                      Object declaringRecord, List<Object> annotations) {
        this.name = name;
        this.type = type;
        this.genericType = genericType;
        this.accessor = accessor;
        this.declaringRecord = declaringRecord;
        this.annotations = annotations != null ? annotations : Collections.emptyList();
    }

    public String getName() {
        return name;
    }

    public Object getType() {
        return type;
    }

    public Type getGenericType() {
        return genericType;
    }

    /** The generated record accessor ({@code ScriptMethod}). */
    public Object getAccessor() {
        return accessor;
    }

    public Object getDeclaringRecord() {
        return declaringRecord;
    }

    public Object[] getAnnotations() {
        return annotations.toArray();
    }

    @Override
    public String toString() {
        return String.valueOf(type) + " " + name;
    }
}
