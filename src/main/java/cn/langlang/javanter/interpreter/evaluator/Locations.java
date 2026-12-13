package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.runtime.model.*;
import java.lang.reflect.Array;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** Bind the receiver and index before evaluating the RHS. A store returns the converted value. */
final class Locations {
    record Slot(Supplier<Object> read, UnaryOperator<Object> write) {
        Object get() { return read.get(); }
        Object set(Object value) { return write.apply(value); }
    }

    private final Interpreter engine;

    Locations(Interpreter engine) { this.engine = engine; }

    Slot bind(Expression expression) {
        if (expression instanceof ParenthesizedExpression parens) return bind(parens.getExpression());
        if (expression instanceof IdentifierExpression id) return variable(id.getName());
        if (expression instanceof ArrayAccessExpression element) {
            Object array = engine.evaluateExpression(element.getArray());
            int index = ValueConversions.toInt(engine.evaluateExpression(element.getIndex()));
            return new Slot(() -> Array.get(array, index), value -> {
                Class<?> component = array.getClass().getComponentType();
                Object converted = component.isPrimitive() ? ValueConversions.coerce(value, component.getName()) : value;
                Array.set(array, index, converted);
                return converted;
            });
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

    private Slot variable(String name) {
        var env = engine.getCurrentEnv();
        var slot = env.resolve(name);
        if (slot != null) return new Slot(slot::get, slot::set);
        var self = env.getThisObject();
        if (self != null && self.hasField(name)) return field(self.getScriptClass(), self, name);
        for (var owner = env.getCurrentClass(); owner != null; owner = owner.getEnclosingClass()) {
            if (owner.getField(name) != null) return field(owner, self, name);
        }
        throw new IllegalArgumentException("Cannot resolve symbol: '" + name + "'");
    }

    private Slot field(ScriptClass type, RuntimeObject object, String name) {
        ScriptField field = type.getField(name);
        if (field == null) throw new IllegalArgumentException("Unknown field: " + name);
        AccessController.checkFieldAccess(field, type, engine.getCurrentEnv());
        if (field.isStatic()) {
            var owner = field.getDeclaringClass() == null ? type : field.getDeclaringClass();
            engine.initializeClass(owner);
            return new Slot(() -> owner.staticValue(name), value -> {
                Object converted = ValueConversions.coerceToField(value, field);
                owner.putStaticFieldValue(name, converted);
                return converted;
            });
        }
        if (object == null) throw new IllegalArgumentException("Instance field requires a receiver: " + name);
        return new Slot(() -> object.getField(name), value -> {
            Object converted = ValueConversions.coerceToField(value, field);
            object.setField(name, converted);
            return converted;
        });
    }
}
