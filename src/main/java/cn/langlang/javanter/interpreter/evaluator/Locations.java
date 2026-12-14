package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.runtime.environment.Location;
import cn.langlang.javanter.runtime.model.*;
import java.lang.reflect.Array;

/** Bind the receiver and index before evaluating the RHS. A store returns the converted value. */
final class Locations {
    private record StaticField(ScriptClass owner, ScriptField field) implements Location {
        public Object get() { return owner.staticValue(field.getName()); }

        public Object set(Object value) {
            Object converted = ValueConversions.coerceToField(value, field);
            owner.putStaticFieldValue(field.getName(), converted);
            return converted;
        }
    }

    private record Element(Object array, int index) implements Location {
        public Object get() { return readElement(array, index); }

        public Object set(Object value) {
            Class<?> component = array.getClass().getComponentType();
            Object converted = component.isPrimitive() ? ValueConversions.coerce(value, component.getName()) : value;
            if (array instanceof int[] ints && converted instanceof Integer i) ints[index] = i;
            else if (array instanceof long[] longs && converted instanceof Long l) longs[index] = l;
            else Array.set(array, index, converted);
            return converted;
        }
    }

    static Object readElement(Object array, int index) {
        if (array instanceof int[] ints) return ints[index];
        if (array instanceof long[] longs) return longs[index];
        if (array instanceof Object[] objects) return objects[index];
        return Array.get(array, index);
    }

    private final Interpreter engine;

    Locations(Interpreter engine) { this.engine = engine; }

    Location bind(Expression expression) {
        if (expression instanceof ParenthesizedExpression parens) return bind(parens.getExpression());
        if (expression instanceof IdentifierExpression id) return variable(id.getName());
        if (expression instanceof ArrayAccessExpression element) {
            Object array = engine.evaluateExpression(element.getArray());
            int index = ValueConversions.toInt(engine.evaluateExpression(element.getIndex()));
            return new Element(array, index);
        }
        if (expression instanceof FieldAccessExpression access) {
            Object receiver = engine.evaluateExpression(access.getTarget());
            String name = access.getFieldName();
            if (receiver instanceof ScriptClass type) return field(type, null, name);
            if (receiver instanceof RuntimeObject object) return field(object.getScriptClass(), object, name);
            if (receiver == null) throw new NullPointerException("Cannot assign field " + name);
        }
        throw new IllegalArgumentException("Invalid assignment target at line " + expression.getLine());
    }

    private Location variable(String name) {
        var env = engine.getCurrentEnv();
        var slot = env.resolve(name);
        if (slot != null) return slot;
        var self = env.getThisObject();
        if (self != null && self.hasField(name)) return field(self.getScriptClass(), self, name);
        for (var owner = env.getCurrentClass(); owner != null; owner = owner.getEnclosingClass()) {
            if (owner.getField(name) != null) return field(owner, self, name);
        }
        throw new IllegalArgumentException("Cannot resolve symbol: '" + name + "'");
    }

    private Location field(ScriptClass type, RuntimeObject object, String name) {
        ScriptField field = type.getField(name);
        if (field == null) throw new IllegalArgumentException("Unknown field: " + name);
        AccessController.checkFieldAccess(field, type, engine.getCurrentEnv());
        if (field.isStatic()) {
            var owner = field.getDeclaringClass() == null ? type : field.getDeclaringClass();
            engine.initializeClass(owner);
            return new StaticField(owner, field);
        }
        if (object == null) throw new IllegalArgumentException("Instance field requires a receiver: " + name);
        return new InstanceField(object, field);
    }
}
