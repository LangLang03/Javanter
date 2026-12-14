package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.runtime.NumericUtils;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.environment.Location;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptField;
import java.util.function.Supplier;

/** A resolved instance field. Keep the receiver, but read and write its live value on every use. */
public record InstanceField(RuntimeObject receiver, ScriptField field) implements Location {
    @Override public Object get() { return receiver.getField(field.getName()); }

    @Override public Object set(Object value) {
        Object converted = ValueConversions.coerceToField(value, field);
        receiver.setField(field.getName(), converted);
        return converted;
    }

    /** Only bind a stable receiver. In particular, never evaluate a call or initialize a class here. */
    public static InstanceField forLoop(Environment scope, Expression target) {
        Object receiver = scope.getThisObject();
        String name;
        if (target instanceof FieldAccessExpression access) {
            name = access.getFieldName();
            if (access.getTarget() instanceof IdentifierExpression id) {
                var slot = scope.resolvePrivateLocal(id.getName());
                receiver = slot == null ? null : slot.storedValue();
            } else if (!(access.getTarget() instanceof ThisExpression)) return null;
        } else if (target instanceof IdentifierExpression id && !scope.hasVariable(id.getName())) {
            name = id.getName();
        } else return null;
        if (receiver == null || receiver.getClass() != RuntimeObject.class) return null;
        var object = (RuntimeObject) receiver;
        var type = object.getScriptClass();
        var field = type.getField(name);
        if (field == null || field.isStatic() || (field.getModifiers() & Modifier.VOLATILE) != 0) return null;
        var declared = field.getType();
        if (declared == null || declared.getArrayDimensions() != 0
                || !("int".equals(declared.getName()) || "long".equals(declared.getName()))) return null;
        try {
            AccessController.checkFieldAccess(field, type, scope);
        } catch (IllegalArgumentException denied) {
            // The assignment may be in an untaken branch. Let the interpreter report it if reached.
            return null;
        }
        return new InstanceField(object, field);
    }

    public Runnable assignment(TokenType op, Supplier<Object> rhs) {
        if (op == TokenType.ASSIGN) return () -> set(rhs.get());
        return () -> set(Operators.binary(op, get(), rhs.get()));
    }

    public Runnable increment(TokenType op) {
        return switch (op) {
            case PLUSPLUS -> () -> set(NumericUtils.increment(get()));
            case MINUSMINUS -> () -> set(NumericUtils.decrement(get()));
            default -> null;
        };
    }
}
