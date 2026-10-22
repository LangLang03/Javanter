package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.declaration.InterfaceDeclaration;
import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.model.TypeMatcher;
import cn.langlang.javanter.runtime.model.*;
import java.lang.reflect.*;
import java.util.*;

/**
 * Dispatches member access/invocation for reflection value objects
 * ({@link Class}, {@link Method}, {@link Field}, {@link Constructor}) and for script
 * reflection handles ({@link ScriptClass}, {@link ScriptMethod}, {@link ScriptField}).
 *
 * <p>Extracted from the former {@code StandardLibrary} God Class.</p>
 */
class ReflectionMemberDispatcher {
    private static final int METHOD_MATCH_EXACT_TYPE = 10;
    private static final int METHOD_MATCH_PRIMITIVE = 5;
    private static final int METHOD_MATCH_COMPATIBLE = 1;

    private final ExecutionEngine interpreter;
    private final LambdaSupport lambdaSupport;
    private final ScriptReflectionDispatcher scriptReflection;

    ReflectionMemberDispatcher(ExecutionEngine interpreter, LambdaSupport lambdaSupport) {
        this.interpreter = interpreter;
        this.lambdaSupport = lambdaSupport;
        this.scriptReflection = new ScriptReflectionDispatcher(interpreter);
    }

    // Script reflection handles are dispatched to their own component.
    Object invokeScriptClassMethod(ScriptClass scriptClass, String methodName, List<Object> args) {
        return scriptReflection.invokeScriptClassMethod(scriptClass, methodName, args);
    }

    Object invokeScriptMethodMethod(ScriptMethod scriptMethod, String methodName, List<Object> args) {
        return scriptReflection.invokeScriptMethodMethod(scriptMethod, methodName, args);
    }

    Object invokeScriptFieldMethod(ScriptField scriptField, String methodName, List<Object> args) {
        return scriptReflection.invokeScriptFieldMethod(scriptField, methodName, args);
    }

    Object invokeClassMethod(Class<?> clazz, String methodName, List<Object> args) {
        try {
            switch (methodName) {
                case "forName": {
                    String className = (String) args.get(0);
                    // Script classes are not on the host classpath; resolve them from the
                    // interpreter environment first.
                    ScriptClass scriptClass = interpreter.getGlobalEnv().getClass(className);
                    if (scriptClass != null) {
                        return scriptClass;
                    }
                    return Class.forName(className);
                }
                case "getName":
                    return clazz.getName();
                case "getSimpleName":
                    return clazz.getSimpleName();
                case "getCanonicalName":
                    return clazz.getCanonicalName();
                case "isInterface":
                    return clazz.isInterface();
                case "isArray":
                    return clazz.isArray();
                case "isPrimitive":
                    return clazz.isPrimitive();
                case "isAnnotation":
                    return clazz.isAnnotation();
                case "isEnum":
                    return clazz.isEnum();
                case "getSuperclass":
                    return clazz.getSuperclass();
                case "getInterfaces":
                    return clazz.getInterfaces();
                case "getMethods":
                    return clazz.getMethods();
                case "getDeclaredMethods":
                    return clazz.getDeclaredMethods();
                case "getFields":
                    return clazz.getFields();
                case "getDeclaredFields":
                    return clazz.getDeclaredFields();
                case "getConstructors":
                    return clazz.getConstructors();
                case "getDeclaredConstructors":
                    return clazz.getDeclaredConstructors();
                case "getMethod":
                    String methodNameArg = (String) args.get(0);
                    Class<?>[] paramTypes = extractParamTypes(args, 1);
                    return clazz.getMethod(methodNameArg, paramTypes);
                case "getDeclaredMethod":
                    String declaredMethodName = (String) args.get(0);
                    Class<?>[] declaredParamTypes = extractParamTypes(args, 1);
                    return clazz.getDeclaredMethod(declaredMethodName, declaredParamTypes);
                case "getField":
                    return clazz.getField((String) args.get(0));
                case "getDeclaredField":
                    return clazz.getDeclaredField((String) args.get(0));
                case "getConstructor":
                    return clazz.getConstructor(extractParamTypes(args, 0));
                case "getDeclaredConstructor":
                    return clazz.getDeclaredConstructor(extractParamTypes(args, 0));
                case "newInstance":
                    return clazz.getDeclaredConstructor().newInstance();
                case "getClassLoader":
                    return clazz.getClassLoader();
                case "getModifiers":
                    return clazz.getModifiers();
                case "getPackage":
                    return clazz.getPackage();
                case "getTypeName":
                    return clazz.getTypeName();
                case "isRecord":
                    return clazz.isRecord();
                case "isSealed":
                    return clazz.isSealed();
                case "isSynthetic":
                case "isHidden":
                    return false;
                case "getRecordComponents":
                    return clazz.getRecordComponents();
                case "getPermittedSubclasses":
                    return clazz.getPermittedSubclasses();
                case "getNestHost":
                    return clazz.getNestHost();
                case "getNestMembers":
                    return clazz.getNestMembers();
                case "getDeclaringClass":
                    return clazz.getDeclaringClass();
                case "getEnclosingClass":
                    return clazz.getEnclosingClass();
                case "getEnclosingMethod":
                    return clazz.getEnclosingMethod();
                case "getEnclosingConstructor":
                    return clazz.getEnclosingConstructor();
                case "getDeclaredClasses":
                    return clazz.getDeclaredClasses();
                case "getClasses":
                    return clazz.getClasses();
                case "getEnumConstants":
                    return clazz.getEnumConstants();
                case "getTypeParameters":
                    return clazz.getTypeParameters();
                case "getGenericSuperclass":
                    return clazz.getGenericSuperclass();
                case "getGenericInterfaces":
                    return clazz.getGenericInterfaces();
                case "getAnnotations":
                    return clazz.getAnnotations();
                case "getDeclaredAnnotations":
                    return clazz.getDeclaredAnnotations();
                case "getAnnotation":
                    return clazz.getAnnotation(annotationClass(args.get(0)));
                case "getDeclaredAnnotation":
                    return clazz.getDeclaredAnnotation(annotationClass(args.get(0)));
                case "isAnnotationPresent":
                    return clazz.isAnnotationPresent(annotationClass(args.get(0)));
                case "cast":
                    if (args.get(0) instanceof ScriptClass) {
                        // Script class handles are the interpreter's Class values.
                        if (clazz == Object.class) {
                            return args.get(0);
                        }
                        throw new ClassCastException("Cannot cast script class handle to "
                                + clazz.getName());
                    }
                    return clazz.cast(args.get(0));
                case "isInstance":
                    if (args.get(0) instanceof ScriptClass) {
                        return clazz == Object.class;
                    }
                    return clazz.isInstance(args.get(0));
                case "isAssignableFrom":
                    Object assignableCandidate = args.get(0);
                    if (assignableCandidate instanceof ScriptClass) {
                        return clazz == Object.class
                                || scriptClassMatchesHostType((ScriptClass) assignableCandidate, clazz);
                    }
                    return clazz.isAssignableFrom((Class<?>) assignableCandidate);
                default:
                    return invokeStaticMethodByReflection(clazz, methodName, args);
            }
        } catch (Exception e) {
            throw new RuntimeException("Reflection error: " + e.getMessage(), e);
        }
    }
    
    @SuppressWarnings("unchecked")
    private Class<? extends java.lang.annotation.Annotation> annotationClass(Object value) {
        if (value instanceof Class) {
            return (Class<? extends java.lang.annotation.Annotation>) value;
        }
        throw new IllegalArgumentException("Expected an annotation Class argument, got: " + value);
    }

    private boolean scriptClassMatchesHostType(ScriptClass scriptClass, Class<?> hostType) {
        if (scriptClass == null) {
            return false;
        }
        if (scriptClass.getName().equals(hostType.getSimpleName())
                || scriptClass.getQualifiedName().equals(hostType.getName())) {
            return true;
        }
        for (ScriptClass iface : scriptClass.getInterfaces()) {
            if (scriptClassMatchesHostType(iface, hostType)) {
                return true;
            }
        }
        return scriptClassMatchesHostType(scriptClass.getSuperClass(), hostType);
    }

    private Object invokeStaticMethodByReflection(Class<?> clazz, String methodName, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : new ArrayList<>();

        java.lang.reflect.Method bestMatch =
                ReflectionInvoker.findBestMatch(clazz, methodName, effectiveArgs, true, lambdaSupport.argumentConverter());
        if (bestMatch != null) {
            if (!java.lang.reflect.Modifier.isStatic(bestMatch.getModifiers())) {
                throw new RuntimeException("Method '" + methodName + "' is not static on "
                        + clazz.getName());
            }
            return ReflectionInvoker.invokeStaticMethod(bestMatch, effectiveArgs, lambdaSupport.argumentConverter());
        }

        throw new RuntimeException("Static method not found: " + clazz.getName() + "." + methodName);
    }
    
    private int computeMethodMatchScore(java.lang.reflect.Method method, List<Object> args, boolean isVarArgs) {
        Class<?>[] paramTypes = method.getParameterTypes();
        int score = 0;
        
        int fixedParams = isVarArgs ? paramTypes.length - 1 : paramTypes.length;
        
        for (int i = 0; i < fixedParams && i < args.size(); i++) {
            Object arg = args.get(i);
            Class<?> paramType = paramTypes[i];
            
            if (arg == null) {
                score += METHOD_MATCH_COMPATIBLE;
            } else if (paramType.isInstance(arg)) {
                score += METHOD_MATCH_EXACT_TYPE;
            } else if (paramType.isPrimitive() && arg instanceof Number) {
                score += METHOD_MATCH_PRIMITIVE;
            } else {
                score += METHOD_MATCH_COMPATIBLE;
            }
        }
        
        if (isVarArgs && args.size() >= fixedParams) {
            score += METHOD_MATCH_PRIMITIVE;
        }
        
        return score;
    }
    
    private Object[] convertArgsForVarargsMethod(java.lang.reflect.Method method, List<Object> args) {
        Class<?>[] paramTypes = method.getParameterTypes();
        int fixedParams = paramTypes.length - 1;
        Object[] converted = new Object[paramTypes.length];
        
        for (int i = 0; i < fixedParams; i++) {
            Object arg = args.get(i);
            Class<?> paramType = paramTypes[i];
            converted[i] = convertSingleArg(arg, paramType);
        }
        
        Class<?> varargType = paramTypes[fixedParams];
        Class<?> componentType = varargType.getComponentType();
        int varargCount = args.size() - fixedParams;
        Object varargArray = java.lang.reflect.Array.newInstance(componentType, varargCount);
        
        for (int i = 0; i < varargCount; i++) {
            Object arg = args.get(fixedParams + i);
            Object convertedArg = convertSingleArg(arg, componentType);
            java.lang.reflect.Array.set(varargArray, i, convertedArg);
        }
        converted[fixedParams] = varargArray;
        
        return converted;
    }
    
    private Object convertSingleArg(Object arg, Class<?> paramType) {
        if (arg == null) {
            return null;
        } else if (arg instanceof LambdaObject) {
            return lambdaSupport.convertLambda((LambdaObject) arg, paramType);
        } else if (arg instanceof MethodReferenceObject) {
            return lambdaSupport.convertMethodReference((MethodReferenceObject) arg, paramType);
        } else if (paramType == int.class) {
            return ((Number) arg).intValue();
        } else if (paramType == long.class) {
            return ((Number) arg).longValue();
        } else if (paramType == double.class) {
            return ((Number) arg).doubleValue();
        } else if (paramType == float.class) {
            return ((Number) arg).floatValue();
        } else if (paramType == boolean.class) {
            return arg;
        } else if (paramType == char.class) {
            return arg;
        } else if (paramType == byte.class) {
            return ((Number) arg).byteValue();
        } else if (paramType == short.class) {
            return ((Number) arg).shortValue();
        } else {
            return arg;
        }
    }
    
    private Object[] convertArgsForMethod(java.lang.reflect.Method method, List<Object> args) {
        Class<?>[] paramTypes = method.getParameterTypes();
        Object[] converted = new Object[args.size()];
        
        for (int i = 0; i < args.size(); i++) {
            Object arg = args.get(i);
            Class<?> paramType = paramTypes[i];
            
            if (arg == null) {
                converted[i] = null;
            } else if (arg instanceof LambdaObject) {
                converted[i] = lambdaSupport.convertLambda((LambdaObject) arg, paramType);
            } else if (arg instanceof MethodReferenceObject) {
                converted[i] = lambdaSupport.convertMethodReference((MethodReferenceObject) arg, paramType);
            } else if (paramType.isArray()) {
                if (paramType.isInstance(arg)) {
                    converted[i] = arg;
                } else if (arg instanceof List) {
                    List<?> list = (List<?>) arg;
                    Class<?> componentType = paramType.getComponentType();
                    if (componentType == int.class) {
                        int[] arr = new int[list.size()];
                        for (int j = 0; j < list.size(); j++) {
                            arr[j] = ((Number) list.get(j)).intValue();
                        }
                        converted[i] = arr;
                    } else if (componentType == long.class) {
                        long[] arr = new long[list.size()];
                        for (int j = 0; j < list.size(); j++) {
                            arr[j] = ((Number) list.get(j)).longValue();
                        }
                        converted[i] = arr;
                    } else if (componentType == double.class) {
                        double[] arr = new double[list.size()];
                        for (int j = 0; j < list.size(); j++) {
                            arr[j] = ((Number) list.get(j)).doubleValue();
                        }
                        converted[i] = arr;
                    } else {
                        converted[i] = list.toArray();
                    }
                } else if (arg instanceof Object[]) {
                    Object[] objArr = (Object[]) arg;
                    Class<?> componentType = paramType.getComponentType();
                    if (componentType == int.class) {
                        int[] arr = new int[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null ? ((Number) objArr[j]).intValue() : 0;
                        }
                        converted[i] = arr;
                    } else if (componentType == long.class) {
                        long[] arr = new long[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null ? ((Number) objArr[j]).longValue() : 0L;
                        }
                        converted[i] = arr;
                    } else if (componentType == double.class) {
                        double[] arr = new double[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null ? ((Number) objArr[j]).doubleValue() : 0.0;
                        }
                        converted[i] = arr;
                    } else if (componentType == float.class) {
                        float[] arr = new float[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null ? ((Number) objArr[j]).floatValue() : 0.0f;
                        }
                        converted[i] = arr;
                    } else if (componentType == boolean.class) {
                        boolean[] arr = new boolean[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null && (Boolean) objArr[j];
                        }
                        converted[i] = arr;
                    } else if (componentType == char.class) {
                        char[] arr = new char[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null ? (Character) objArr[j] : '\0';
                        }
                        converted[i] = arr;
                    } else if (componentType == byte.class) {
                        byte[] arr = new byte[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null ? ((Number) objArr[j]).byteValue() : 0;
                        }
                        converted[i] = arr;
                    } else if (componentType == short.class) {
                        short[] arr = new short[objArr.length];
                        for (int j = 0; j < objArr.length; j++) {
                            arr[j] = objArr[j] != null ? ((Number) objArr[j]).shortValue() : 0;
                        }
                        converted[i] = arr;
                    } else {
                        converted[i] = arg;
                    }
                } else {
                    converted[i] = arg;
                }
            } else if (paramType == int.class) {
                converted[i] = ((Number) arg).intValue();
            } else if (paramType == long.class) {
                converted[i] = ((Number) arg).longValue();
            } else if (paramType == double.class) {
                converted[i] = ((Number) arg).doubleValue();
            } else if (paramType == float.class) {
                converted[i] = ((Number) arg).floatValue();
            } else if (paramType == boolean.class) {
                converted[i] = arg;
            } else if (paramType == char.class) {
                converted[i] = arg;
            } else if (paramType == byte.class) {
                converted[i] = ((Number) arg).byteValue();
            } else if (paramType == short.class) {
                converted[i] = ((Number) arg).shortValue();
            } else {
                converted[i] = arg;
            }
        }
        
        return converted;
    }
    
    private Class<?>[] extractParamTypes(List<Object> args, int startIndex) {
        if (args.size() <= startIndex) {
            return new Class<?>[0];
        }
        List<Class<?>> types = new ArrayList<>();
        for (int i = startIndex; i < args.size(); i++) {
            Object arg = args.get(i);
            if (arg instanceof Class) {
                types.add((Class<?>) arg);
            }
        }
        return types.toArray(new Class<?>[0]);
    }
    
    Object invokeReflectionMethod(Method method, String methodName, List<Object> args) {
        try {
            if (methodName.equals("invoke")) {
                // Route through the reflection bridge so arguments get converted and
                // target exceptions are unwrapped instead of being swallowed.
                if (args.isEmpty()) {
                    return ReflectionInvoker.invokeMethod(null, method, new ArrayList<>());
                }
                Object invokeTarget = args.get(0);
                List<Object> invokeArgs = args.size() > 1
                        ? new ArrayList<>(args.subList(1, args.size())) : new ArrayList<>();
                return ReflectionInvoker.invokeMethod(invokeTarget, method, invokeArgs);
            }
            
            switch (methodName) {
                case "getName":
                    return method.getName();
                case "getReturnType":
                    return method.getReturnType();
                case "getParameterTypes":
                    return method.getParameterTypes();
                case "getGenericReturnType":
                    return method.getGenericReturnType();
                case "getGenericParameterTypes":
                    return method.getGenericParameterTypes();
                case "getGenericExceptionTypes":
                    return method.getGenericExceptionTypes();
                case "getParameters":
                    return method.getParameters();
                case "getParameterCount":
                    return method.getParameterCount();
                case "getParameterAnnotations":
                    return method.getParameterAnnotations();
                case "getExceptionTypes":
                    return method.getExceptionTypes();
                case "getTypeParameters":
                    return method.getTypeParameters();
                case "getDeclaringClass":
                    return method.getDeclaringClass();
                case "getModifiers":
                    return method.getModifiers();
                case "isVarArgs":
                    return method.isVarArgs();
                case "isDefault":
                    return method.isDefault();
                case "isSynthetic":
                    return method.isSynthetic();
                case "isBridge":
                    return method.isBridge();
                case "setAccessible":
                    method.setAccessible((Boolean) args.get(0));
                    return null;
                case "trySetAccessible":
                    method.trySetAccessible();
                    return true;
                case "getAnnotation":
                    return method.getAnnotation(annotationClass(args.get(0)));
                case "getDeclaredAnnotation":
                    return method.getDeclaredAnnotation(annotationClass(args.get(0)));
                case "getAnnotations":
                    return method.getAnnotations();
                case "getDeclaredAnnotations":
                    return method.getDeclaredAnnotations();
                case "isAnnotationPresent":
                    return method.isAnnotationPresent(annotationClass(args.get(0)));
                case "isAccessible":
                    return method.canAccess(null) || method.isAccessible();
                default:
                    return null;
            }
        } catch (Exception e) {
            throw new RuntimeException("Method reflection error: " + e.getMessage(), e);
        }
    }
    
    Object invokeFieldMethod(Field field, String methodName, List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
            switch (methodName) {
                case "getName":
                    return field.getName();
                case "getType":
                    return field.getType();
                case "getDeclaringClass":
                    return field.getDeclaringClass();
                case "getModifiers":
                    return field.getModifiers();
                case "setAccessible":
                    field.setAccessible((Boolean) effectiveArgs.get(0));
                    return null;
                case "getGenericType":
                    return field.getGenericType();
                case "getAnnotation":
                    return field.getAnnotation(annotationClass(effectiveArgs.get(0)));
                case "getDeclaredAnnotation":
                    return field.getDeclaredAnnotation(annotationClass(effectiveArgs.get(0)));
                case "getAnnotations":
                    return field.getAnnotations();
                case "getDeclaredAnnotations":
                    return field.getDeclaredAnnotations();
                case "isAnnotationPresent":
                    return field.isAnnotationPresent(annotationClass(effectiveArgs.get(0)));
                case "isEnumConstant":
                    return field.isEnumConstant();
                case "isSynthetic":
                    return field.isSynthetic();
                case "trySetAccessible":
                    field.trySetAccessible();
                    return true;
                case "isAccessible":
                    return field.canAccess(targetArg(effectiveArgs)) || field.isAccessible();
                case "get":
                    return readField(field, effectiveArgs);
                case "getInt":
                    return field.getInt(targetArg(effectiveArgs));
                case "getLong":
                    return field.getLong(targetArg(effectiveArgs));
                case "getDouble":
                    return field.getDouble(targetArg(effectiveArgs));
                case "getFloat":
                    return field.getFloat(targetArg(effectiveArgs));
                case "getBoolean":
                    return field.getBoolean(targetArg(effectiveArgs));
                case "getChar":
                    return field.getChar(targetArg(effectiveArgs));
                case "getByte":
                    return field.getByte(targetArg(effectiveArgs));
                case "getShort":
                    return field.getShort(targetArg(effectiveArgs));
                case "set":
                    field.set(targetArg(effectiveArgs),
                            ReflectionInvoker.convertArgument(effectiveArgs.size() > 1
                                    ? effectiveArgs.get(1) : null, field.getType()));
                    return null;
                case "setInt":
                    field.setInt(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).intValue());
                    return null;
                case "setLong":
                    field.setLong(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).longValue());
                    return null;
                case "setDouble":
                    field.setDouble(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).doubleValue());
                    return null;
                case "setBoolean":
                    field.setBoolean(targetArg(effectiveArgs), (Boolean) effectiveArgs.get(1));
                    return null;
                case "setChar":
                    field.setChar(targetArg(effectiveArgs),
                            effectiveArgs.get(1) instanceof Character
                                    ? (Character) effectiveArgs.get(1)
                                    : (char) ((Number) effectiveArgs.get(1)).intValue());
                    return null;
                case "setFloat":
                    field.setFloat(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).floatValue());
                    return null;
                case "setByte":
                    field.setByte(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).byteValue());
                    return null;
                case "setShort":
                    field.setShort(targetArg(effectiveArgs), ((Number) effectiveArgs.get(1)).shortValue());
                    return null;
                default:
                    // Legacy calling convention: no member name known, infer get/set from
                    // the argument list. Kept only as a last resort.
                    return invokeFieldByNameInference(field, effectiveArgs);
            }
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Field reflection error: " + e.getMessage(), e);
        }
    }

    private Object targetArg(List<Object> args) {
        return args.isEmpty() ? null : args.get(0);
    }

    private Object readField(Field field, List<Object> args) throws IllegalAccessException {
        Object target = targetArg(args);
        if (field.getType() == int.class) return field.getInt(target);
        if (field.getType() == long.class) return field.getLong(target);
        if (field.getType() == double.class) return field.getDouble(target);
        if (field.getType() == float.class) return field.getFloat(target);
        if (field.getType() == boolean.class) return field.getBoolean(target);
        if (field.getType() == char.class) return field.getChar(target);
        if (field.getType() == short.class) return field.getShort(target);
        if (field.getType() == byte.class) return field.getByte(target);
        return field.get(target);
    }

    private Object invokeFieldByNameInference(Field field, List<Object> args) throws IllegalAccessException {
        if (args.isEmpty()) {
            return readField(field, args);
        }
        Object first = args.get(0);
        if (args.size() == 1 && first instanceof String) {
            return invokeFieldMethod(field, (String) first, new ArrayList<>());
        }
        if (args.size() == 1) {
            return readField(field, args);
        }
        field.set(first, ReflectionInvoker.convertArgument(args.get(1), field.getType()));
        return null;
    }
    
    Object invokeConstructorMethod(Constructor<?> constructor, String methodName,
                                   List<Object> args) {
        try {
            List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
            switch (methodName) {
                case "newInstance":
                    return ReflectionInvoker.invokeConstructor(constructor, effectiveArgs);
                case "getName":
                    return constructor.getName();
                case "getParameterTypes":
                    return constructor.getParameterTypes();
                case "getGenericParameterTypes":
                    return constructor.getGenericParameterTypes();
                case "getParameters":
                    return constructor.getParameters();
                case "getParameterCount":
                    return constructor.getParameterCount();
                case "getParameterAnnotations":
                    return constructor.getParameterAnnotations();
                case "getExceptionTypes":
                    return constructor.getExceptionTypes();
                case "getGenericExceptionTypes":
                    return constructor.getGenericExceptionTypes();
                case "getTypeParameters":
                    return constructor.getTypeParameters();
                case "getDeclaringClass":
                    return constructor.getDeclaringClass();
                case "getModifiers":
                    return constructor.getModifiers();
                case "isVarArgs":
                    return constructor.isVarArgs();
                case "isSynthetic":
                    return constructor.isSynthetic();
                case "setAccessible":
                    constructor.setAccessible((Boolean) effectiveArgs.get(0));
                    return null;
                case "trySetAccessible":
                    constructor.trySetAccessible();
                    return true;
                case "getAnnotation":
                    return constructor.getAnnotation(annotationClass(effectiveArgs.get(0)));
                case "getDeclaredAnnotation":
                    return constructor.getDeclaredAnnotation(annotationClass(effectiveArgs.get(0)));
                case "getAnnotations":
                    return constructor.getAnnotations();
                case "getDeclaredAnnotations":
                    return constructor.getDeclaredAnnotations();
                case "isAnnotationPresent":
                    return constructor.isAnnotationPresent(annotationClass(effectiveArgs.get(0)));
                case "isAccessible":
                    return constructor.isAccessible();
                default:
                    // Member-name-less legacy call: treat the arguments as constructor
                    // arguments for a `newInstance` invocation.
                    return ReflectionInvoker.invokeConstructor(constructor, effectiveArgs);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Constructor reflection error: " + e.getMessage(), e);
        }
    }
}
