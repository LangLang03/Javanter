package cn.langlang.javanter.runtime.environment;

import java.util.function.UnaryOperator;
import java.util.function.Supplier;

/** A resolved lexical slot. Reads and writes keep using this binding during RHS evaluation. */
public final class Variable {
    private final String name;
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

    public Object set(Object next) {
        checkWritable();
        value = convert.apply(next);
        return value;
    }

    void checkWritable() {
        if (readOnly) throw new IllegalArgumentException("Cannot assign to read-only variable '" + name + "'");
    }
}
