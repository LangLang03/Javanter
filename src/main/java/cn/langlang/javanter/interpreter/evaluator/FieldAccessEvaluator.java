package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.FieldAccessExpression;
import cn.langlang.javanter.ast.expression.IdentifierExpression;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.interpreter.Interpreter;
import java.util.function.Function;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.nativesupport.StandardLibrary;
import cn.langlang.javanter.runtime.nativesupport.TypeRegistry;
import java.util.*;

/**
 * Field access evaluation for script objects, script classes, host classes/objects,
 * arrays and the standard-library holders.
 *
 * <p>Extracted from {@code ExpressionEvaluator}.</p>
 */
class FieldAccessEvaluator {
    private final Function<Expression, Object> expressionEvaluator;
    private final Interpreter interpreter;
    private final TypeRegistry typeRegistry;

    FieldAccessEvaluator(Function<Expression, Object> expressionEvaluator, Interpreter interpreter,
                         TypeRegistry typeRegistry) {
        this.expressionEvaluator = expressionEvaluator;
        this.interpreter = interpreter;
        this.typeRegistry = typeRegistry;
    }

    Object evaluate(FieldAccessExpression node) {
        // Fully-qualified host class reference (java.util.Arrays, java.time.DayOfWeek,
        // java.util.stream.Collectors...). Java allows the qualified form everywhere;
        // previously only type positions and `new` worked, so `java.util.Arrays.asList`
        // failed with "Cannot resolve symbol: 'java'".
        if (mayBeQualifiedClassName(node)) {
            String dottedName = dottedName(node);
            if (dottedName != null) {
                Class<?> hostClass = typeRegistry.getClassLiteral(dottedName);
                if (hostClass != null) {
                    return hostClass;
                }
            }
        }

        Object target = expressionEvaluator.apply(node.getTarget());

        if (node.getFieldName().equals("class")) {
            if (target instanceof Class) {
                return target;
            }
            if (target instanceof ScriptClass) {
                String className = ((ScriptClass) target).getQualifiedName();
                Class<?> clazz = typeRegistry.getClassLiteral(className);
                if (clazz != null) {
                    return clazz;
                }
            }
            if (target == null && node.getTarget() instanceof IdentifierExpression) {
                String className = ((IdentifierExpression) node.getTarget()).getName();
                Class<?> clazz = typeRegistry.getClassLiteral(className);
                if (clazz != null) {
                    return clazz;
                }
            }
        }

        if (target instanceof ScriptClass) {
            ScriptClass scriptClass = (ScriptClass) target;
            if (scriptClass instanceof ScriptEnum) {
                // Accessing an enum constant is an active use of the enum class: its
                // static initializers must run first.
                interpreter.initializeClass(scriptClass);
                RuntimeObject constant = ((ScriptEnum) scriptClass)
                        .getConstant(node.getFieldName());
                if (constant != null) {
                    return constant;
                }
            }
            ScriptField field = scriptClass.getField(node.getFieldName());
            if (field != null) {
                if (!field.isStatic()) {
                    throw new RuntimeException("Cannot access non-static field '" + node.getFieldName() +
                        "' from class '" + scriptClass.getName() + "'");
                }
                AccessController.checkFieldAccess(field, scriptClass, interpreter.getCurrentEnv());
                // Reading a static field must trigger class initialization first.
                interpreter.initializeClass(scriptClass);
                String varName = scriptClass.staticFieldKey(node.getFieldName());
                if (interpreter.getCurrentEnv().hasVariable(varName)) {
                    return interpreter.getCurrentEnv().getVariable(varName);
                }
                if (interpreter.getGlobalEnv().hasVariable(varName)) {
                    return interpreter.getGlobalEnv().getVariable(varName);
                }
                return cn.langlang.javanter.runtime.TypeConstants.getDefaultValue(
                        field.getType() != null ? field.getType().getName() : null);
            }

            // Nested type accessed through its enclosing type: `Outer.Inner`.
            ScriptClass nested = scriptClass.getNestedType(node.getFieldName());
            if (nested == null) {
                nested = interpreter.getGlobalEnv().getClass(
                        scriptClass.getQualifiedName() + "." + node.getFieldName());
            }
            if (nested != null) {
                return nested;
            }

            if (interpreter.getCurrentEnv().hasVariable(node.getFieldName())) {
                return interpreter.getCurrentEnv().getVariable(node.getFieldName());
            }
        }

        if (target instanceof Class) {
            Class<?> clazz = (Class<?>) target;
            java.lang.reflect.Field field = findField(clazz, node.getFieldName());
            if (field != null) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    throw new RuntimeException("Cannot access non-static field '" + node.getFieldName() +
                        "' from class '" + clazz.getName() + "'");
                }
                try {
                    return field.get(null);
                } catch (IllegalAccessException e) {
                    throw new RuntimeException("Cannot access field '" + node.getFieldName()
                            + "' of " + clazz.getName() + ": " + e.getMessage(), e);
                }
            }
            // Fall through: Class pseudo-members (e.g. array `.length`) are handled below.
        }

        if (target instanceof RuntimeObject) {
            RuntimeObject obj = (RuntimeObject) target;
            ScriptField field = obj.getScriptClass().getField(node.getFieldName());
            if (field == null) {
                // Reading a non-existent field must fail instead of silently yielding null.
                throw new RuntimeException("Field '" + node.getFieldName() + "' not found in class '"
                        + obj.getScriptClass().getName() + "'");
            }
            AccessController.checkFieldAccess(field, obj.getScriptClass(), interpreter.getCurrentEnv());
            return obj.getField(node.getFieldName());
        }

        if (target != null && target.getClass().isArray()) {
            if (node.getFieldName().equals("length")) {
                // Handles Object[] as well as primitive arrays such as float[]/short[].
                return java.lang.reflect.Array.getLength(target);
            }
        }

        if (target instanceof StandardLibrary.SystemHolder) {
            return ((StandardLibrary.SystemHolder) target).getField(node.getFieldName());
        }

        if (target == null) {
            throw new NullPointerException("Cannot read field '" + node.getFieldName()
                    + "' because the target is null");
        }

        return interpreter.getStdLib().getField(target, node.getFieldName());
    }

    /** Finds a public field (including inherited ones), or returns {@code null}. */
    private java.lang.reflect.Field findField(Class<?> clazz, String name) {
        try {
            return clazz.getField(name);
        } catch (NoSuchFieldException e) {
            // Hidden/package-private constants are still readable through reflection;
            // search the declared fields of the hierarchy explicitly.
            for (Class<?> current = clazz; current != null; current = current.getSuperclass()) {
                try {
                    java.lang.reflect.Field field = current.getDeclaredField(name);
                    field.setAccessible(true);
                    return field;
                } catch (NoSuchFieldException ignored) {
                    // keep searching
                }
            }
            return null;
        }
    }

    /** Dotted path of a pure identifier/field-access chain, or null for other shapes. */
    private String dottedName(Expression expression) {
        if (expression instanceof IdentifierExpression) {
            return ((IdentifierExpression) expression).getName();
        }
        if (expression instanceof FieldAccessExpression) {
            FieldAccessExpression access = (FieldAccessExpression) expression;
            String base = dottedName(access.getTarget());
            return base == null ? null : base + "." + access.getFieldName();
        }
        return null;
    }

    /**
     * Only attempt qualified-class resolution when the left-most identifier is not a
     * variable/class in scope. This keeps ordinary {@code obj.field} evaluation off the
     * {@code Class.forName} path.
     */
    private boolean mayBeQualifiedClassName(FieldAccessExpression node) {
        Expression base = node.getTarget();
        while (base instanceof FieldAccessExpression) {
            base = ((FieldAccessExpression) base).getTarget();
        }
        if (!(base instanceof IdentifierExpression)) {
            return false;
        }
        String root = ((IdentifierExpression) base).getName();
        return !interpreter.getCurrentEnv().hasVariable(root)
                && !interpreter.getCurrentEnv().hasClass(root);
    }

}
