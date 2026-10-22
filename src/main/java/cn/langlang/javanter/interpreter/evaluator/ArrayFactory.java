package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.ArrayInitializerExpression;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.TypeConstants;
import java.util.List;
import java.util.function.Function;

/**
 * Array creation and array-literal construction.
 *
 * <p>Extracted from {@code ExpressionEvaluator}: array shape/typing rules are a
 * separate concern from expression evaluation, and this is the single place that maps
 * a declared element type to a primitive/reference array.</p>
 */
final class ArrayFactory {
    private ArrayFactory() {}

    /**
     * Creates an array from an initializer such as {@code {1, 2, 3}}. The nesting depth
     * is inferred from the initializer itself and the result is converted to the
     * declared component type (so {@code new int[]{...}} is an {@code int[]}).
     */
    static Object createWithInitializer(Type elementType, ArrayInitializerExpression initializer,
                                        Function<Expression, Object> evaluator) {
        Object initializerArray = createFromInitializer(elementType, initializer, evaluator);
        int totalDimensions = 1 + initializerDepth(initializer);
        Class<?> component = primitiveClass(elementType.getName());
        Class<?> arrayType = java.lang.reflect.Array
                .newInstance(component, new int[totalDimensions]).getClass();
        return TypeConverter.convertToArray(initializerArray, arrayType);
    }

    private static Object createFromInitializer(Type elementType,
                                                ArrayInitializerExpression initializer,
                                                Function<Expression, Object> evaluator) {
        if (initializer == null) {
            return null;
        }
        List<Expression> elements = initializer.getElements();
        Object[] array = new Object[elements.size()];
        for (int i = 0; i < elements.size(); i++) {
            Expression elem = elements.get(i);
            if (elem instanceof ArrayInitializerExpression) {
                array[i] = createFromInitializer(elementType,
                        (ArrayInitializerExpression) elem, evaluator);
            } else {
                array[i] = evaluator.apply(elem);
            }
        }
        return array;
    }

    private static int initializerDepth(ArrayInitializerExpression initializer) {
        if (initializer == null) {
            return 0;
        }
        int maxDepth = 0;
        for (Expression element : initializer.getElements()) {
            if (element instanceof ArrayInitializerExpression) {
                maxDepth = Math.max(maxDepth,
                        1 + initializerDepth((ArrayInitializerExpression) element));
            }
        }
        return maxDepth;
    }

    /** Creates an n-dimensional array with the given dimension sizes. */
    static Object createArray(Type elementType, int[] dimensions) {
        return createArray(elementType, dimensions, 0);
    }

    private static Object createArray(Type elementType, int[] dimensions, int depth) {
        int size = dimensions[depth];

        if (depth == dimensions.length - 1) {
            switch (elementType.getName()) {
                case "int": return new int[size];
                case "long": return new long[size];
                case "short": return new short[size];
                case "byte": return new byte[size];
                case "char": return new char[size];
                case "boolean": return new boolean[size];
                case "float": return new float[size];
                case "double": return new double[size];
                default: return new Object[size];
            }
        }

        Object[] array = new Object[size];
        for (int i = 0; i < size; i++) {
            array[i] = createArray(elementType, dimensions, depth + 1);
        }
        return array;
    }

    static Class<?> getPrimitiveArrayType(String typeName) {
        switch (typeName) {
            case "int": return int.class;
            case "long": return long.class;
            case "short": return short.class;
            case "byte": return byte.class;
            case "char": return char.class;
            case "boolean": return boolean.class;
            case "float": return float.class;
            case "double": return double.class;
            default: return null;
        }
    }

    static Class<?> getArrayClass(Class<?> componentType, int dimensions) {
        if (dimensions == 1) {
            return java.lang.reflect.Array.newInstance(componentType, 0).getClass();
        }
        int[] dims = new int[dimensions];
        return java.lang.reflect.Array.newInstance(componentType, dims).getClass();
    }

    private static Class<?> primitiveClass(String typeName) {
        Class<?> primitive = TypeConstants.getPrimitiveClass(typeName);
        return primitive != null ? primitive : Object.class;
    }
    /**
     * Stores a value into an array slot, converting it to the component type
     * (primitive arrays get their primitive value, e.g. an Integer into a long[]).
     */
    static void setElement(Object array, int index, Object value,
                           cn.langlang.javanter.interpreter.Interpreter interpreter) {
        if (array instanceof Object[]) {
            ((Object[]) array)[index] = value;
        } else if (array instanceof int[]) {
            ((int[]) array)[index] = interpreter.toInt(value);
        } else if (array instanceof long[]) {
            ((long[]) array)[index] = interpreter.toLong(value);
        } else if (array instanceof double[]) {
            ((double[]) array)[index] = interpreter.toDouble(value);
        } else if (array instanceof float[]) {
            ((float[]) array)[index] = interpreter.toFloat(value);
        } else if (array instanceof boolean[]) {
            ((boolean[]) array)[index] = interpreter.toBoolean(value);
        } else if (array instanceof char[]) {
            ((char[]) array)[index] = interpreter.toChar(value);
        } else if (array instanceof byte[]) {
            ((byte[]) array)[index] = interpreter.toByte(value);
        } else if (array instanceof short[]) {
            ((short[]) array)[index] = interpreter.toShort(value);
        }
    }

}
