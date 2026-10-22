package cn.langlang.javanter.runtime.reflect;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reflection view of an annotation whose type is declared in script code (or cannot be
 * resolved to a host annotation interface). Host annotations are exposed as dynamic
 * proxies implementing their real interface instead.
 */
public final class ScriptAnnotationValue {
    private final String typeName;
    private final Object annotationType;
    private final Map<String, Object> values;

    public ScriptAnnotationValue(String typeName, Object annotationType,
                                 Map<String, Object> values) {
        this.typeName = typeName;
        this.annotationType = annotationType;
        this.values = values != null ? new LinkedHashMap<>(values) : new LinkedHashMap<>();
    }

    public String getTypeName() {
        return typeName;
    }

    /** Script class handle for the annotation type, when registered. */
    public Object getAnnotationType() {
        return annotationType;
    }

    public Map<String, Object> getValues() {
        return Collections.unmodifiableMap(values);
    }

    public Object getValue(String elementName) {
        return values.get(elementName);
    }

    @Override
    public String toString() {
        return "@" + typeName + values;
    }
}
