package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.List;

/**
 * Class initialization (static fields + static initializer blocks) and main-method
 * discovery.
 *
 * <p>Extracted from {@code Interpreter} to keep the interpreter focused on execution
 * orchestration instead of class-lifecycle details.</p>
 */
public class ClassInitializer {
    private final Interpreter interpreter;

    public ClassInitializer(Interpreter interpreter) {
        this.interpreter = interpreter;
    }

    public void initializeClass(ScriptClass scriptClass) {
        if (scriptClass.isInitialized()) return;
        
        if (scriptClass.getSuperClass() != null) {
            initializeClass(scriptClass.getSuperClass());
        }
        
        for (ScriptField field : scriptClass.getFields().values()) {
            if (field.isStatic()) {
                String fieldKey = scriptClass.getName() + "." + field.getName();
                if (!interpreter.getGlobalEnv().hasVariable(fieldKey)) {
                    Object value = null;
                    if (field.getInitializer() != null) {
                        Environment previous = interpreter.getCurrentEnv();
                        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());
                        interpreter.getCurrentEnv().setCurrentClass(scriptClass);
                        try {
                            value = field.getInitializer().accept(interpreter.getExpressionEvaluator());
                            value = convertArrayInitializer(field.getType(), value);
                        } finally {
                            interpreter.setCurrentEnv(previous);
                        }
                    } else {
                        value = getDefaultValue(field.getType());
                    }
                    interpreter.getGlobalEnv().defineVariable(fieldKey, value);
                }
            }
        }
        
        for (InitializerBlock init : scriptClass.getStaticInitializers()) {
            Environment previous = interpreter.getCurrentEnv();
            interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());
            interpreter.getCurrentEnv().setCurrentClass(scriptClass);
            
            try {
                init.accept(interpreter.getStatementExecutor());
            } finally {
                interpreter.setCurrentEnv(previous);
            }
        }
        
        scriptClass.setInitialized(true);
    }
    
    /**
     * Converts an array initializer value ({@code Object[]} from the parser) into a
     * properly typed array matching the declared field type.
     */
    Object convertArrayInitializer(cn.langlang.javanter.ast.type.Type type, Object value) {
        if (type == null || value == null || type.getArrayDimensions() == 0) {
            return value;
        }
        Class<?> component = TypeConstants.getPrimitiveClass(type.getName());
        if (component == null) {
            component = Object.class;
        }
        Class<?> arrayType = java.lang.reflect.Array
                .newInstance(component, new int[type.getArrayDimensions()]).getClass();
        return cn.langlang.javanter.runtime.TypeConverter.convertToArray(value, arrayType);
    }

    private Object getDefaultValue(cn.langlang.javanter.ast.type.Type type) {
        if (type == null) return null;
        return TypeConstants.getDefaultValue(type.getName());
    }
    
    public ScriptMethod findMainMethod(String className) {
        ScriptClass scriptClass = interpreter.getGlobalEnvironment().getClass(className);
        if (scriptClass == null) return null;

        List<ScriptMethod> methods = scriptClass.getMethods("main");
        for (ScriptMethod method : methods) {
            if (method.isStatic() && method.getParameters().size() == 1) {
                Type paramType = method.getParameters().get(0).getType();
                String typeName = paramType.getName();
                if ((typeName.equals(TypeConstants.STRING)
                        || typeName.equals(TypeConstants.STRING_QUALIFIED))
                        && paramType.getArrayDimensions() == 1) {
                    return method;
                }
            }
        }
        return null;
    }
}
