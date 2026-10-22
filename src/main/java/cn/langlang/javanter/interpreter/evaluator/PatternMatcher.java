package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.declaration.RecordDeclaration;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.ast.misc.Pattern;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.runtime.model.TypeMatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Java 21 pattern matching (type patterns and record deconstruction patterns).
 *
 * <p>Returns the variables bound by a successful match instead of writing them into an
 * environment, so the caller decides the scope (each switch case gets its own scope)
 * and guards can be evaluated with the bindings visible.</p>
 */
final class PatternMatcher {
    private final Interpreter interpreter;
    private final TypeCoercion typeCoercion;

    PatternMatcher(Interpreter interpreter, TypeCoercion typeCoercion) {
        this.interpreter = interpreter;
        this.typeCoercion = typeCoercion;
    }

    /**
     * @return the bound variables when {@code value} matches {@code pattern}, or
     *         {@code null} when it does not. A type pattern never matches {@code null}
     *         (Java requires an explicit {@code case null}).
     */
    Map<String, Object> match(Object value, Pattern pattern) {
        if (value == null || pattern == null || pattern.getType() == null) {
            return null;
        }
        Type type = pattern.getType();
        if (!matchesType(value, type)) {
            return null;
        }

        Map<String, Object> bindings = new LinkedHashMap<>();
        if (pattern.isRecordPattern()) {
            List<Object> components = recordComponents(value, pattern);
            for (int i = 0; i < components.size(); i++) {
                Map<String, Object> nested = match(components.get(i), pattern.getComponents().get(i));
                if (nested == null) {
                    return null;
                }
                bindings.putAll(nested);
            }
        } else if (pattern.getVariableName() != null) {
            bindings.put(pattern.getVariableName(), value);
        }
        return bindings;
    }

    private boolean matchesType(Object value, Type type) {
        if (type.getArrayDimensions() > 0) {
            return matchesArrayType(value, type.getName(), type.getArrayDimensions());
        }
        if ("var".equals(type.getName())) {
            return true;
        }
        return typeCoercion.isTypeCompatible(value, type);
    }

    /**
     * Array type patterns. The interpreter stores reference arrays as {@code Object[]}
     * (it does not track the declared component type at runtime), so a reference array
     * pattern is matched by checking the component type of every element. Empty arrays
     * therefore match any reference component (documented approximation).
     */
    private boolean matchesArrayType(Object value, String componentName, int dimensions) {
        if (value == null || !value.getClass().isArray()) {
            return false;
        }
        if (dimensions == 1) {
            Class<?> primitive = TypeConstants.getPrimitiveClass(componentName);
            if (primitive != null) {
                return value.getClass().getComponentType() == primitive;
            }
            if ("Object".equals(componentName) || "java.lang.Object".equals(componentName)) {
                return true;
            }
            ScriptClass scriptComponent = interpreter.resolveClass(
                    new Type(null, componentName, new ArrayList<>(), 0, new ArrayList<>()));
            Class<?> hostComponent = TypeMatcher.resolveHostClass(componentName);
            int length = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < length; i++) {
                Object element = java.lang.reflect.Array.get(value, i);
                if (element == null) {
                    continue;
                }
                if (scriptComponent != null) {
                    if (!(element instanceof RuntimeObject)
                            || !scriptComponent.isAssignableFrom(
                                    ((RuntimeObject) element).getScriptClass())) {
                        return false;
                    }
                } else if (hostComponent != null) {
                    if (!hostComponent.isInstance(element)) {
                        return false;
                    }
                } else {
                    return false;
                }
            }
            return true;
        }
        int length = java.lang.reflect.Array.getLength(value);
        for (int i = 0; i < length; i++) {
            if (!matchesArrayType(java.lang.reflect.Array.get(value, i), componentName,
                    dimensions - 1)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Record component values in declaration order, for script and host records.
     *
     * <p>Illegal deconstruction targets fail loudly (Java rejects them at compile time)
     * instead of silently behaving like "no match".</p>
     */
    private List<Object> recordComponents(Object value, Pattern pattern) {
        int expected = pattern.getComponents().size();
        if (value instanceof RuntimeObject) {
            RuntimeObject runtimeObject = (RuntimeObject) value;
            ScriptClass scriptClass = runtimeObject.getScriptClass();
            if (!isRecordClass(scriptClass)) {
                throw interpreter.createException("Deconstruction pattern requires a record type, but '"
                        + scriptClass.getName() + "' is not a record");
            }
            List<String> names = recordComponentNames(scriptClass);
            if (names.size() != expected) {
                throw interpreter.createException("Record pattern for '" + scriptClass.getName()
                        + "' expects " + names.size() + " components but the pattern has "
                        + expected);
            }
            List<Object> components = new ArrayList<>();
            for (String name : names) {
                components.add(readScriptComponent(runtimeObject, name));
            }
            return components;
        }
        if (value.getClass().isRecord()) {
            java.lang.reflect.RecordComponent[] recordComponents =
                    value.getClass().getRecordComponents();
            if (recordComponents.length != expected) {
                throw interpreter.createException("Record pattern for '"
                        + value.getClass().getName() + "' expects " + recordComponents.length
                        + " components but the pattern has " + expected);
            }
            List<Object> components = new ArrayList<>();
            try {
                for (java.lang.reflect.RecordComponent component : recordComponents) {
                    java.lang.reflect.Method accessor = component.getAccessor();
                    accessor.setAccessible(true);
                    components.add(accessor.invoke(value));
                }
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException("Cannot read record components of "
                        + value.getClass().getName() + ": " + e.getMessage(), e);
            }
            return components;
        }
        throw interpreter.createException("Deconstruction pattern requires a record type, but value is "
                + value.getClass().getName());
    }

    /** Reads a component through its accessor (a record accessor may be overridden). */
    private Object readScriptComponent(RuntimeObject runtimeObject, String componentName) {
        ScriptMethod accessor = runtimeObject.getScriptClass()
                .getMethod(componentName, new ArrayList<>());
        if (accessor != null && !accessor.isStatic()) {
            return interpreter.invokeMethod(runtimeObject, accessor, new ArrayList<>());
        }
        return runtimeObject.getField(componentName);
    }

    private boolean isRecordClass(ScriptClass scriptClass) {
        return scriptClass.getAstNode() instanceof RecordDeclaration
                || (scriptClass.getModifiers() & Modifier.RECORD) != 0;
    }

    private List<String> recordComponentNames(ScriptClass scriptClass) {
        if (scriptClass.getAstNode() instanceof RecordDeclaration) {
            RecordDeclaration declaration = (RecordDeclaration) scriptClass.getAstNode();
            List<String> names = new ArrayList<>();
            for (RecordDeclaration.RecordComponent component : declaration.getComponents()) {
                names.add(component.getName());
            }
            return names;
        }
        // Programmatically created record class: non-static fields in declaration order.
        List<String> names = new ArrayList<>();
        for (cn.langlang.javanter.runtime.model.ScriptField field
                : scriptClass.getFields().values()) {
            if (!field.isStatic()) {
                names.add(field.getName());
            }
        }
        return names;
    }
}
