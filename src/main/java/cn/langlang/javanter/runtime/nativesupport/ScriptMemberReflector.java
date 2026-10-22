package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.reflect.ReflectionAnnotations;
import cn.langlang.javanter.runtime.reflect.ReflectionTypes;
import cn.langlang.javanter.runtime.reflect.ScriptParameter;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;

/**
 * Java reflection API subset over script {@link ScriptMethod} and {@link ScriptField}
 * handles.
 *
 * <p>Split out of the former script reflection dispatcher.</p>
 */
final class ScriptMemberReflector {
    private static final List<Object> NO_ANNOTATIONS = Collections.emptyList();
    private final ExecutionEngine interpreter;
    private final ScriptReflectionMetadata metadata;

    ScriptMemberReflector(ExecutionEngine interpreter) {
        this.interpreter = interpreter;
        this.metadata = new ScriptReflectionMetadata(interpreter);
    }

    Object invokeScriptMethodMethod(ScriptMethod scriptMethod, String methodName,
                                    List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
            switch (methodName) {
                case "getName":
                    return scriptMethod.getName();
                case "getReturnType":
                    return resolveTypeValue(scriptMethod.getReturnType());
                case "getGenericReturnType":
                    return ReflectionTypes.valueOf(scriptMethod.getReturnType(),
                            scriptMethod.getDeclaringClass(), scriptMethod);
                case "getParameterTypes":
                    return ReflectionSupport.arrayOf(resolveTypeValues(parameterTypes(scriptMethod)));
                case "getGenericParameterTypes":
                    return ReflectionSupport.arrayOf(ReflectionTypes.valuesOf(parameterTypes(scriptMethod),
                            scriptMethod.getDeclaringClass(), scriptMethod));
                case "getParameters":
                    return ReflectionSupport.arrayOf(parameters(scriptMethod));
                case "getParameterCount":
                    return scriptMethod.getParameters().size();
                case "getParameterAnnotations":
                    return ReflectionSupport.arrayOf(parameterAnnotations(scriptMethod));
                case "getExceptionTypes":
                    return ReflectionSupport.arrayOf(resolveTypeValues(scriptMethod.getExceptionTypes()));
                case "getGenericExceptionTypes":
                    return ReflectionSupport.arrayOf(ReflectionTypes.valuesOf(scriptMethod.getExceptionTypes(),
                            scriptMethod.getDeclaringClass(), scriptMethod));
                case "getTypeParameters":
                    return ReflectionSupport.arrayOf(metadata.typeVariables(scriptMethod.getTypeParameters(),
                            scriptMethod.getDeclaringClass(), scriptMethod));
                case "getDeclaringClass":
                    return scriptMethod.getDeclaringClass();
                case "getModifiers":
                    return scriptMethod.getModifiers();
                case "getAnnotations":
                case "getDeclaredAnnotations":
                    return ReflectionSupport.arrayOf(metadata.annotationsOf(scriptMethod));
                case "getAnnotation":
                case "getDeclaredAnnotation":
                    return metadata.findMethodAnnotationValue(scriptMethod, effectiveArgs.get(0));
                case "isAnnotationPresent":
                    return metadata.findMethodAnnotationValue(scriptMethod, effectiveArgs.get(0)) != null;
                case "isStatic":
                    return scriptMethod.isStatic();
                case "isVarArgs":
                    return scriptMethod.isVarArgs();
                case "isDefault":
                    return scriptMethod.isDefault();
                case "isConstructor":
                    return scriptMethod.isConstructor();
                case "isSynthetic":
                case "isBridge":
                    return false;
                case "setAccessible":
                case "trySetAccessible":
                    return "trySetAccessible".equals(methodName) ? Boolean.TRUE : null;
                case "isAccessible":
                    return true;
                case "invoke": {
                    if (effectiveArgs.isEmpty()) {
                        throw new IllegalArgumentException(
                                "Method.invoke requires a target receiver");
                    }
                    Object receiver = effectiveArgs.get(0);
                    List<Object> callArgs = new ArrayList<>(
                            effectiveArgs.subList(1, effectiveArgs.size()));
                    Object target = scriptMethod.isStatic() ? null : receiver;
                    return interpreter.invokeMethod(target, scriptMethod, callArgs);
                }
                case "newInstance": {
                    ScriptClass declaringClass = scriptMethod.getDeclaringClass();
                    if (declaringClass == null) {
                        throw ReflectionInvoker.propagate(
                                new InstantiationException("Constructor has no declaring class"));
                    }
                    return interpreter.instantiate(declaringClass, effectiveArgs);
                }
                case "toString":
                    return "ScriptMethod[" + scriptMethod.getName() + "]";
                default:
                    return null;
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("ScriptMethod reflection error: " + e.getMessage(), e);
        }
    }

    private List<cn.langlang.javanter.ast.type.Type> parameterTypes(ScriptMethod method) {
        List<cn.langlang.javanter.ast.type.Type> types = new ArrayList<>();
        for (ParameterDeclaration parameter : method.getParameters()) {
            types.add(parameter.getType());
        }
        return types;
    }

    private List<ScriptParameter> parameters(ScriptMethod method) {
        List<ScriptParameter> parameters = new ArrayList<>();
        List<ParameterDeclaration> declared = method.getParameters();
        for (int i = 0; i < declared.size(); i++) {
            ParameterDeclaration parameter = declared.get(i);
            boolean varArgs = method.isVarArgs() && i == declared.size() - 1;
            List<Object> annotations = parameter.getAnnotations().isEmpty()
                    ? NO_ANNOTATIONS
                    : ReflectionAnnotations.values(parameter.getAnnotations(),
                            method.getDeclaringClass(), interpreter);
            cn.langlang.javanter.ast.type.Type parameterType = parameter.getType();
            if (varArgs && parameterType != null) {
                // Java reflection exposes a varargs parameter as its array type.
                parameterType = new cn.langlang.javanter.ast.type.Type(parameterType.getToken(),
                        parameterType.getName(), parameterType.getTypeArguments(),
                        parameterType.getArrayDimensions() + 1, parameterType.getAnnotations());
            }
            parameters.add(new ScriptParameter(parameter.getName(), parameter.getModifiers(),
                    resolveTypeValue(parameterType),
                    ReflectionTypes.valueOf(parameterType, method.getDeclaringClass(), method),
                    varArgs, annotations, method));
        }
        return parameters;
    }

    private List<List<Object>> parameterAnnotations(ScriptMethod method) {
        List<List<Object>> result = new ArrayList<>();
        for (ParameterDeclaration parameter : method.getParameters()) {
            result.add(parameter.getAnnotations().isEmpty() ? NO_ANNOTATIONS
                    : ReflectionAnnotations.values(parameter.getAnnotations(),
                            method.getDeclaringClass(), interpreter));
        }
        return result;
    }

    Object invokeScriptFieldMethod(ScriptField scriptField, String methodName, List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
            switch (methodName) {
                case "getName":
                    return scriptField.getName();
                case "getType":
                    return resolveTypeValue(scriptField.getType());
                case "getGenericType":
                    return ReflectionTypes.valueOf(scriptField.getType(),
                            scriptField.getDeclaringClass(), null);
                case "getDeclaringClass":
                    return scriptField.getDeclaringClass();
                case "getModifiers":
                    return scriptField.getModifiers();
                case "getAnnotations":
                case "getDeclaredAnnotations":
                    return ReflectionSupport.arrayOf(metadata.annotationsOf(scriptField));
                case "getAnnotation":
                case "getDeclaredAnnotation":
                    return metadata.findFieldAnnotationValue(scriptField, effectiveArgs.get(0));
                case "isAnnotationPresent":
                    return metadata.findFieldAnnotationValue(scriptField, effectiveArgs.get(0)) != null;
                case "isStatic":
                    return scriptField.isStatic();
                case "isFinal":
                    return scriptField.isFinal();
                case "isEnumConstant":
                case "isSynthetic":
                    return false;
                case "setAccessible":
                case "trySetAccessible":
                    return "trySetAccessible".equals(methodName) ? Boolean.TRUE : null;
                case "isAccessible":
                    return true;
                case "get":
                    return readScriptField(scriptField, effectiveArgs);
                case "getInt":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).intValue();
                case "getLong":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).longValue();
                case "getDouble":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).doubleValue();
                case "getFloat":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).floatValue();
                case "getBoolean":
                    return (Boolean) readScriptField(scriptField, effectiveArgs);
                case "getShort":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).shortValue();
                case "getByte":
                    return ((Number) readScriptField(scriptField, effectiveArgs)).byteValue();
                case "getChar": {
                    Object character = readScriptField(scriptField, effectiveArgs);
                    return character instanceof Character ? character
                            : (char) ((Number) character).intValue();
                }
                case "set":
                case "setInt":
                case "setLong":
                case "setDouble":
                case "setFloat":
                case "setBoolean":
                case "setShort":
                case "setByte":
                case "setChar":
                    writeScriptField(scriptField, effectiveArgs);
                    return null;
                case "getAnnotatedType":
                    throw new UnsupportedOperationException(
                            "Field.getAnnotatedType() is not supported for script fields");
                case "toString":
                    return "ScriptField[" + scriptField.getName() + "]";
                default:
                    return null;
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("ScriptField reflection error: " + e.getMessage(), e);
        }
    }

    private Object readScriptField(ScriptField scriptField, List<Object> args) {
        if (scriptField.isStatic()) {
            interpreter.initializeClass(scriptField.getDeclaringClass());
            return interpreter.getGlobalEnv().getVariable(staticFieldKey(scriptField));
        }
        Object receiver = args.isEmpty() ? null : args.get(0);
        if (!(receiver instanceof RuntimeObject)) {
            throw new IllegalArgumentException("Field.get requires a script object receiver for "
                    + scriptField.getName());
        }
        return ((RuntimeObject) receiver).getField(scriptField.getName());
    }

    private void writeScriptField(ScriptField scriptField, List<Object> args) {
        Object value = args.size() > 1 ? args.get(1) : null;
        value = coerceFieldValue(value, scriptField.getType());
        if (scriptField.isStatic()) {
            interpreter.initializeClass(scriptField.getDeclaringClass());
            interpreter.getGlobalEnv().defineVariable(staticFieldKey(scriptField), value);
            return;
        }
        Object receiver = args.isEmpty() ? null : args.get(0);
        if (!(receiver instanceof RuntimeObject)) {
            throw new IllegalArgumentException("Field.set requires a script object receiver for "
                    + scriptField.getName());
        }
        ((RuntimeObject) receiver).setField(scriptField.getName(), value);
    }

    private Object coerceFieldValue(Object value, cn.langlang.javanter.ast.type.Type fieldType) {
        if (value == null || fieldType == null || fieldType.getArrayDimensions() > 0) {
            return value;
        }
        ScriptClass scriptClass = interpreter.getGlobalEnv().getClass(fieldType.getName());
        if (scriptClass != null) {
            return value;
        }
        Class<?> targetClass = TypeConstants.getPrimitiveClass(fieldType.getName());
        if (targetClass == null) {
            targetClass = cn.langlang.javanter.runtime.model.TypeMatcher
                    .resolveHostClass(fieldType.getName());
        }
        return targetClass == null ? value : TypeConverter.convertToType(value, targetClass);
    }

    private String staticFieldKey(ScriptField scriptField) {
        ScriptClass declaringClass = scriptField.getDeclaringClass();
        String className = declaringClass != null ? declaringClass.getName() : "";
        return className + "." + scriptField.getName();
    }
    private Object resolveTypeValue(cn.langlang.javanter.ast.type.Type type) {
        return ReflectionSupport.resolveTypeValue(interpreter, type);
    }

    private List<Object> resolveTypeValues(List<cn.langlang.javanter.ast.type.Type> types) {
        return ReflectionSupport.resolveTypeValues(interpreter, types);
    }

}
