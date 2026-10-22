package cn.langlang.javanter.runtime;

import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Structural value equality/hashing for script values.
 *
 * <p>Plain {@link Object#equals(Object)} is not enough for the interpreter's value
 * space: array contents must be compared element-wise and nested {@link RuntimeObject}
 * instances must be compared by their fields (otherwise generated {@code equals}/
 * {@code hashCode} methods fall back to reference comparison).</p>
 */
public final class DeepValues {
    private DeepValues() {}

    public static boolean equals(Object first, Object second) {
        return equals(first, second, new HashSet<>());
    }

    public static int hashCode(Object value) {
        return hashCode(value, new HashSet<>());
    }

    private static boolean equals(Object first, Object second, Set<Long> visited) {
        if (first == second) {
            return true;
        }
        if (first == null || second == null) {
            return false;
        }
        if (first.getClass().isArray() && second.getClass().isArray()) {
            return Objects.deepEquals(first, second);
        }
        if (first instanceof RuntimeObject && second instanceof RuntimeObject) {
            return runtimeObjectsEqual((RuntimeObject) first, (RuntimeObject) second, visited);
        }
        return first.equals(second);
    }

    private static boolean runtimeObjectsEqual(RuntimeObject first, RuntimeObject second,
                                               Set<Long> visited) {
        if (!Objects.equals(first.getScriptClass(), second.getScriptClass())) {
            return false;
        }
        long key = ((long) System.identityHashCode(first) << 32)
                ^ (System.identityHashCode(second) & 0xffffffffL);
        if (!visited.add(key)) {
            // Cycle: assume equal at this point to terminate.
            return true;
        }
        ScriptClass current = first.getScriptClass();
        while (current != null) {
            for (ScriptField field : current.getFields().values()) {
                if (field.isStatic()) {
                    continue;
                }
                if (!equals(first.getField(field.getName()), second.getField(field.getName()),
                        visited)) {
                    return false;
                }
            }
            current = current.getSuperClass();
        }
        return true;
    }

    private static int hashCode(Object value, Set<Integer> visited) {
        if (value == null) {
            return 0;
        }
        if (value.getClass().isArray()) {
            return Arrays.deepHashCode(new Object[]{value});
        }
        if (value instanceof RuntimeObject) {
            return runtimeObjectHashCode((RuntimeObject) value, visited);
        }
        return value.hashCode();
    }

    private static int runtimeObjectHashCode(RuntimeObject value, Set<Integer> visited) {
        int identity = System.identityHashCode(value);
        if (!visited.add(identity)) {
            return 0;
        }
        int result = Objects.hashCode(value.getScriptClass());
        ScriptClass current = value.getScriptClass();
        while (current != null) {
            for (ScriptField field : current.getFields().values()) {
                if (field.isStatic()) {
                    continue;
                }
                result = 31 * result + hashCode(value.getField(field.getName()), visited);
            }
            current = current.getSuperClass();
        }
        return result;
    }
    /**
     * Human-readable value formatting used by generated {@code toString} methods:
     * arrays print their contents (matching the structural equality semantics),
     * everything else uses {@link String#valueOf(Object)}.
     */
    public static String formatValue(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Object[]) {
            return java.util.Arrays.deepToString((Object[]) value);
        }
        if (value instanceof int[]) {
            return java.util.Arrays.toString((int[]) value);
        }
        if (value instanceof long[]) {
            return java.util.Arrays.toString((long[]) value);
        }
        if (value instanceof double[]) {
            return java.util.Arrays.toString((double[]) value);
        }
        if (value instanceof float[]) {
            return java.util.Arrays.toString((float[]) value);
        }
        if (value instanceof boolean[]) {
            return java.util.Arrays.toString((boolean[]) value);
        }
        if (value instanceof char[]) {
            return java.util.Arrays.toString((char[]) value);
        }
        if (value instanceof byte[]) {
            return java.util.Arrays.toString((byte[]) value);
        }
        if (value instanceof short[]) {
            return java.util.Arrays.toString((short[]) value);
        }
        return String.valueOf(value);
    }

}
