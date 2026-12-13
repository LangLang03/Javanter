package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.runtime.ExecutionContext;
import java.util.*;

/** A script instance resolves calls through its declaring type's session. */
public class RuntimeObject {
    private final ScriptClass scriptClass;
    private final Map<String, Object> fields;
    private final Map<String, Object> capturedVariables;
    /** Backing host instance for script objects that extend a host class. */
    private Object hostObject;
    
    public RuntimeObject(ScriptClass scriptClass) {
        this.scriptClass = scriptClass;
        this.fields = new HashMap<>();
        this.capturedVariables = new HashMap<>();
        // Allocation supplies defaults before even the superclass constructor can call an override.
        for (var type = scriptClass; type != null; type = type.getSuperClass()) {
            for (var field : type.getFields().values()) {
                if (!field.isStatic() && !fields.containsKey(field.getName())) {
                    fields.put(field.getName(), field.defaultValue());
                }
            }
        }
    }
    
    public ScriptClass getScriptClass() { return scriptClass; }

    public Object getHostObject() { return hostObject; }

    public void setHostObject(Object hostObject) { this.hostObject = hostObject; }

    public boolean hasHostObject() { return hostObject != null; }
    
    public Object getField(String name) {
        return fields.get(name);
    }
    
    public void setField(String name, Object value) {
        fields.put(name, value);
    }
    
    public boolean hasField(String name) {
        return fields.containsKey(name);
    }
    
    public void setCapturedVariable(String name, Object value) {
        capturedVariables.put(name, value);
    }
    
    public Object getCapturedVariable(String name) {
        return capturedVariables.get(name);
    }
    
    public boolean hasCapturedVariable(String name) {
        return capturedVariables.containsKey(name);
    }
    
    public Map<String, Object> getCapturedVariables() {
        return capturedVariables;
    }
    
    /**
     * Invokes a method on this object instance.
     *
     * @param methodName The name of the method to invoke
     * @param args The arguments to pass to the method
     * @return The result of the method invocation
     * @throws RuntimeException if no interpreter is available or method is not found
     */
    public Object invokeMethod(String methodName, List<Object> args) {
        ExecutionContext interpreter = scriptClass.context();
        if (interpreter == null) {
            throw new RuntimeException("No execution context available for method invocation");
        }

        // Normalise a null argument list once: the lookup and the invocation below
        // must use the same value, otherwise args.size() NPEs inside the interpreter.
        List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
        ScriptMethod method = scriptClass.getMethod(methodName, effectiveArgs);
        if (method == null) {
            throw new RuntimeException("Method " + methodName + " not found");
        }
        
        return interpreter.invokeMethod(this, method, effectiveArgs);
    }
    
    /**
     * Invokes a method on this object instance with varargs.
     *
     * @param methodName The name of the method to invoke
     * @param args The arguments to pass to the method
     * @return The result of the method invocation
     * @throws RuntimeException if no interpreter is available or method is not found
     */
    public Object invokeMethod(String methodName, Object... args) {
        List<Object> argList = args != null ? Arrays.asList(args) : Collections.emptyList();
        return invokeMethod(methodName, argList);
    }
    
    @Override
    public String toString() {
        if (scriptClass instanceof ScriptEnum) {
            Object name = fields.get(ScriptEnum.NAME_FIELD);
            if (name != null) {
                return name.toString();
            }
        }
        
        ExecutionContext interpreter = scriptClass.context();
        if (interpreter != null) {
            ScriptMethod toStringMethod = scriptClass.getMethod("toString", Collections.emptyList());
            if (toStringMethod != null) {
                try {
                    Object result = interpreter.invokeMethod(this, toStringMethod, Collections.emptyList());
                    if (result != null) {
                        return result.toString();
                    }
                    return "null";
                } catch (Exception e) {
                    return getClass().getName() + "@" + Integer.toHexString(hashCode());
                }
            }
        }
        return getClass().getName() + "@" + Integer.toHexString(hashCode());
    }
}
