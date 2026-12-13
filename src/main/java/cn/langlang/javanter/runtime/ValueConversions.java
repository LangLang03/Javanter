package cn.langlang.javanter.runtime;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.model.ScriptField;

/** Primitive and array conversions shared by typed storage and expression evaluation. */
public final class ValueConversions {
    private ValueConversions() {}

    public static boolean toBoolean(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        return value != null;
    }

    public static int toInt(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        if (value instanceof Character) return (Character) value;
        throw new RuntimeException("Cannot convert to int: " + value);
    }

    public static long toLong(Object value) {
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof Character) return (Character) value;
        throw new RuntimeException("Cannot convert to long: " + value);
    }

    public static float toFloat(Object value) {
        if (value instanceof Number) return ((Number) value).floatValue();
        throw new RuntimeException("Cannot convert to float: " + value);
    }

    public static double toDouble(Object value) {
        if (value instanceof Number) return ((Number) value).doubleValue();
        if (value instanceof Character) return (Character) value;
        throw new RuntimeException("Cannot convert to double: " + value);
    }

    public static char toChar(Object value) {
        if (value instanceof Character) return (Character) value;
        if (value instanceof Number) return (char) ((Number) value).intValue();
        if (value instanceof String && ((String) value).length() == 1) return ((String) value).charAt(0);
        return '\0';
    }

    public static byte toByte(Object value) {
        if (value instanceof Byte) return (Byte) value;
        if (value instanceof Number) return ((Number) value).byteValue();
        if (value instanceof Character) return (byte) (char) (Character) value;
        return (byte) 0;
    }

    public static short toShort(Object value) {
        if (value instanceof Short) return (Short) value;
        if (value instanceof Number) return ((Number) value).shortValue();
        if (value instanceof Character) return (short) (char) (Character) value;
        return (short) 0;
    }

    /**
     * Coerces a value to the primitive type declared for a variable/field.
     *
     * <p>Java types a literal by its own form ({@code 0} is an {@code int}), so a
     * declaration such as {@code long total = 0;} must widen the stored value;
     * otherwise later arithmetic silently overflows at {@code int} width. This is the
     * single place where declaration-driven boxing/widening happens.</p>
     *
     * <p>Reference types, arrays and {@code null} are returned unchanged.</p>
     */
    public static Object coerce(Object value, Type declaredType) {
        if (declaredType == null || declaredType.getArrayDimensions() > 0) {
            return value;
        }
        return coerce(value, declaredType.getName());
    }

    /**
     * Same as {@link #coerce(Object, Type)} for a declared type name. Returns the
     * value unchanged for reference types, {@code null} or unknown names.
     */
    public static Object coerce(Object value, String declaredTypeName) {
        if (value == null || declaredTypeName == null) {
            return value;
        }
        switch (declaredTypeName) {
            case "int":
                return toInt(value);
            case "long":
                return toLong(value);
            case "double":
                return toDouble(value);
            case "float":
                return (value instanceof Character)
                        ? (float) (char) (Character) value : toFloat(value);
            case "char":
                return toChar(value);
            case "byte":
                return toByte(value);
            case "short":
                return toShort(value);
            case "boolean":
                return toBoolean(value);
            default:
                return value;
        }
    }
    /** Coerces a field assignment value to the field's declared type. */
    public static Object coerceToField(Object value,
                                       ScriptField field) {
        if (field == null) {
            return value;
        }
        return coerce(value, field.getType());
    }

    /**
     * Converts an array initializer value ({@code Object[]} from the parser) into a
     * properly typed array matching the declared field type.
     */
    public static Object initialValue(Type type, Object value) {
        if (type == null || value == null || type.getArrayDimensions() == 0) {
            return coerce(value, type);
        }
        Class<?> component = TypeConstants.getPrimitiveClass(type.getName());
        if (component == null) {
            component = Object.class;
        }
        Class<?> arrayType = java.lang.reflect.Array
                .newInstance(component, new int[type.getArrayDimensions()]).getClass();
        return TypeConverter.convertToArray(value, arrayType);
    }
}
