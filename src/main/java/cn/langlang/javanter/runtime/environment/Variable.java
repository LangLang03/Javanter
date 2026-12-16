package cn.langlang.javanter.runtime.environment;

import cn.langlang.javanter.runtime.ValueConversions;
import java.util.function.UnaryOperator;
import java.util.function.Supplier;

/** A resolved lexical slot. Reads and writes keep using this binding during RHS evaluation. */
public final class Variable implements Location {
    record Coercion(String type) implements UnaryOperator<Object> {
        private static final Coercion NONE = new Coercion(null);
        private static final Coercion INT = new Coercion("int");
        private static final Coercion LONG = new Coercion("long");
        private static final Coercion DOUBLE = new Coercion("double");
        private static final Coercion FLOAT = new Coercion("float");
        private static final Coercion BOOLEAN = new Coercion("boolean");
        private static final Coercion CHAR = new Coercion("char");
        private static final Coercion BYTE = new Coercion("byte");
        private static final Coercion SHORT = new Coercion("short");

        /** Primitive converters are stateless; share them across call frames. */
        static Coercion of(String type) {
            if (type == null) return NONE;
            return switch (type) {
                case "int" -> INT;
                case "long" -> LONG;
                case "double" -> DOUBLE;
                case "float" -> FLOAT;
                case "boolean" -> BOOLEAN;
                case "char" -> CHAR;
                case "byte" -> BYTE;
                case "short" -> SHORT;
                default -> new Coercion(type);
            };
        }

        @Override public Object apply(Object next) {
            if (type == null || next == null) return next;
            return switch (type) {
                case "int" -> ValueConversions.toInt(next);
                case "long" -> ValueConversions.toLong(next);
                case "double" -> ValueConversions.toDouble(next);
                case "float" -> next instanceof Character c ? (float) (char) c : ValueConversions.toFloat(next);
                case "boolean" -> ValueConversions.toBoolean(next);
                case "char" -> ValueConversions.toChar(next);
                case "byte" -> ValueConversions.toByte(next);
                case "short" -> ValueConversions.toShort(next);
                default -> next;
            };
        }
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
