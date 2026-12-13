package cn.langlang.javanter.runtime;

public final class NumericUtils {
    private NumericUtils() {}

    public static boolean isNumeric(Object value) {
        return value instanceof Integer || value instanceof Long || value instanceof Byte || value instanceof Short
                || value instanceof Character || value instanceof Float || value instanceof Double;
    }

    public static Number toNumber(Object value) {
        if (value instanceof Number) {
            return (Number) value;
        }
        if (value instanceof Character) {
            return (int) (Character) value;
        }
        throw new IllegalArgumentException("Cannot convert " + value + " to Number");
    }

    public static Object add(Object left, Object right) {
        if (left instanceof String || right instanceof String) {
            return String.valueOf(left) + String.valueOf(right);
        }

        if (left instanceof Double || right instanceof Double) {
            return toNumber(left).doubleValue() + toNumber(right).doubleValue();
        }
        if (left instanceof Float || right instanceof Float) {
            return toNumber(left).floatValue() + toNumber(right).floatValue();
        }
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() + toNumber(right).longValue();
        }
        return toNumber(left).intValue() + toNumber(right).intValue();
    }

    public static Object subtract(Object left, Object right) {
        if (left instanceof Double || right instanceof Double) {
            return toNumber(left).doubleValue() - toNumber(right).doubleValue();
        }
        if (left instanceof Float || right instanceof Float) {
            return toNumber(left).floatValue() - toNumber(right).floatValue();
        }
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() - toNumber(right).longValue();
        }
        return toNumber(left).intValue() - toNumber(right).intValue();
    }

    public static Object multiply(Object left, Object right) {
        if (left instanceof Double || right instanceof Double) {
            return toNumber(left).doubleValue() * toNumber(right).doubleValue();
        }
        if (left instanceof Float || right instanceof Float) {
            return toNumber(left).floatValue() * toNumber(right).floatValue();
        }
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() * toNumber(right).longValue();
        }
        return toNumber(left).intValue() * toNumber(right).intValue();
    }

    public static Object divide(Object left, Object right) {
        if (left instanceof Double || right instanceof Double) {
            return toNumber(left).doubleValue() / toNumber(right).doubleValue();
        }
        if (left instanceof Float || right instanceof Float) {
            return toNumber(left).floatValue() / toNumber(right).floatValue();
        }
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() / toNumber(right).longValue();
        }
        return toNumber(left).intValue() / toNumber(right).intValue();
    }

    public static Object modulo(Object left, Object right) {
        if (left instanceof Double || right instanceof Double) {
            return toNumber(left).doubleValue() % toNumber(right).doubleValue();
        }
        if (left instanceof Float || right instanceof Float) {
            return toNumber(left).floatValue() % toNumber(right).floatValue();
        }
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() % toNumber(right).longValue();
        }
        return toNumber(left).intValue() % toNumber(right).intValue();
    }

    public static Object negate(Object value) {
        if (value instanceof Double) return -((Double) value);
        if (value instanceof Float) return -((Float) value);
        if (value instanceof Long) return -((Long) value);
        if (value instanceof Integer) return -((Integer) value);
        if (value instanceof Short) return -((Short) value);
        if (value instanceof Byte) return -((Byte) value);
        return -toNumber(value).intValue();
    }

    public static Object bitwiseAnd(Object left, Object right) {
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() & toNumber(right).longValue();
        }
        return toNumber(left).intValue() & toNumber(right).intValue();
    }

    public static Object bitwiseOr(Object left, Object right) {
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() | toNumber(right).longValue();
        }
        return toNumber(left).intValue() | toNumber(right).intValue();
    }

    public static Object bitwiseXor(Object left, Object right) {
        if (left instanceof Long || right instanceof Long) {
            return toNumber(left).longValue() ^ toNumber(right).longValue();
        }
        return toNumber(left).intValue() ^ toNumber(right).intValue();
    }

    public static Object bitwiseNot(Object value) {
        if (value instanceof Long) return ~((Long) value);
        return ~toNumber(value).intValue();
    }

    public static Object leftShift(Object left, Object right) {
        if (left instanceof Long) {
            return ((Long) left) << toNumber(right).intValue();
        }
        return toNumber(left).intValue() << toNumber(right).intValue();
    }

    public static Object rightShift(Object left, Object right) {
        if (left instanceof Long) {
            return ((Long) left) >> toNumber(right).intValue();
        }
        return toNumber(left).intValue() >> toNumber(right).intValue();
    }

    public static Object unsignedRightShift(Object left, Object right) {
        if (left instanceof Long) {
            return ((Long) left) >>> toNumber(right).intValue();
        }
        return toNumber(left).intValue() >>> toNumber(right).intValue();
    }

    /** Floating-point predicates have a fourth outcome. NaN is unordered even with itself. */
    public enum Order { LESS, EQUAL, GREATER, UNORDERED }

    public static Order compare(Object left, Object right) {
        Number a = toNumber(left);
        Number b = toNumber(right);
        if (a instanceof Double || b instanceof Double) return floatingOrder(a.doubleValue(), b.doubleValue());
        // Round both operands to float first, including long operands too large to represent exactly.
        if (a instanceof Float || b instanceof Float) return floatingOrder(a.floatValue(), b.floatValue());
        long x = a.longValue();
        long y = b.longValue();
        return x < y ? Order.LESS : x > y ? Order.GREATER : Order.EQUAL;
    }

    private static Order floatingOrder(double x, double y) {
        if (x == y) return Order.EQUAL; // Includes +0.0 and -0.0.
        if (x < y) return Order.LESS;
        if (x > y) return Order.GREATER;
        return Order.UNORDERED;
    }

    public static Object increment(Object value) {
        if (value instanceof Long) return (Long) value + 1L;
        if (value instanceof Double) return (Double) value + 1.0;
        if (value instanceof Float) return (Float) value + 1.0f;
        if (value instanceof Short) return (short) ((Short) value + 1);
        if (value instanceof Byte) return (byte) ((Byte) value + 1);
        if (value instanceof Character) return (char) ((Character) value + 1);
        return toNumber(value).intValue() + 1;
    }

    public static Object decrement(Object value) {
        if (value instanceof Long) return (Long) value - 1L;
        if (value instanceof Double) return (Double) value - 1.0;
        if (value instanceof Float) return (Float) value - 1.0f;
        if (value instanceof Short) return (short) ((Short) value - 1);
        if (value instanceof Byte) return (byte) ((Byte) value - 1);
        if (value instanceof Character) return (char) ((Character) value - 1);
        return toNumber(value).intValue() - 1;
    }
}
