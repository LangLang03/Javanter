package cn.langlang.javanter.runtime.environment;

import cn.langlang.javanter.runtime.ValueConversions;
import java.util.function.UnaryOperator;
import java.util.function.Supplier;

/** A resolved lexical slot. Reads and writes keep using this binding during RHS evaluation. */
public final class Variable implements Location {
    record Coercion(String type) implements UnaryOperator<Object> {
        @Override public Object apply(Object next) { return ValueConversions.coerce(next, type); }
    }

    final String name;
    private final UnaryOperator<Object> convert;
    private final boolean readOnly;
    private final Supplier<Object> reader;
    private Object value;

    Variable(String name, Object initial, UnaryOperator<Object> convert, boolean readOnly) {
        this.name = name;
        this.convert = convert;
        this.readOnly = readOnly;
        this.reader = null;
        this.value = convert.apply(initial);
    }

    Variable(String name, Supplier<Object> reader) {
        this.name = name;
        this.convert = UnaryOperator.identity();
        this.readOnly = true;
        this.reader = reader;
    }

    public Object get() { return reader == null ? value : reader.get(); }

    /** Dynamic readers (e.g. static imports) have no stored value. Never run them during binding. */
    public Object storedValue() { return value; }

    public boolean acceptsIntegralResult(boolean wide) {
        if (readOnly || !(convert instanceof Coercion c)) return false;
        // A var declaration has no narrowing conversion. Only specialize type-stable updates.
        if ("var".equals(c.type)) return wide == (value instanceof Long);
        return "int".equals(c.type) || "long".equals(c.type);
    }

    public Object set(Object next) {
        checkWritable();
        value = convert.apply(next);
        return value;
    }

    void checkWritable() {
        if (readOnly) throw new IllegalArgumentException("Cannot assign to read-only variable '" + name + "'");
    }
}
