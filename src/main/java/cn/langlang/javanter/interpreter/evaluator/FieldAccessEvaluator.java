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
            ScriptField field = scriptClass.getField(node.getFieldName());
            if (field != null) {
                if (!field.isStatic()) {
                    throw new RuntimeException("Cannot access non-static field '" + node.getFieldName() + 
                        "' from class '" + scriptClass.getName() + "'");
                }
                AccessController.checkFieldAccess(field, scriptClass, interpreter.getCurrentEnv());
                String varName = scriptClass.getName() + "." + node.getFieldName();
                if (interpreter.getCurrentEnv().hasVariable(varName)) {
                    return interpreter.getCurrentEnv().getVariable(varName);
                }
                if (interpreter.getGlobalEnv().hasVariable(varName)) {
                    return interpreter.getGlobalEnv().getVariable(varName);
                }
                return null;
            }
            
            if (interpreter.getCurrentEnv().hasVariable(node.getFieldName())) {
                return interpreter.getCurrentEnv().getVariable(node.getFieldName());
            }
        }
        
        if (target instanceof Class) {
            Class<?> clazz = (Class<?>) target;
            try {
                java.lang.reflect.Field field = clazz.getField(node.getFieldName());
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    return field.get(null);
                } else {
                    throw new RuntimeException("Cannot access non-static field '" + node.getFieldName() + 
                        "' from class '" + clazz.getName() + "'");
                }
            } catch (NoSuchFieldException e) {
            } catch (IllegalAccessException e) {
            }
            try {
                for (java.lang.reflect.Field field : clazz.getFields()) {
                    if (field.getName().equals(node.getFieldName())) {
                        if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                            return field.get(null);
                        } else {
                            throw new RuntimeException("Cannot access non-static field '" + node.getFieldName() + 
                                "' from class '" + clazz.getName() + "'");
                        }
                    }
                }
            } catch (Exception e) {
                if (e instanceof RuntimeException) throw (RuntimeException) e;
            }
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
        
        return interpreter.getStdLib().getField(target, node.getFieldName());
    }
    
}
