package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.ScriptClass;
import java.lang.reflect.*;
import java.util.*;

/**
 * Dispatches operations on a host {@link Class} handle
 * ({@code String.class.getMethods()}, {@code Class.forName(...)}, ...).
 *
 * <p>Split out of the former {@code ReflectionMemberDispatcher}, which mixed Class,
 * Method, Field and Constructor handle handling in one 700-line class.</p>
 */
final class HostClassDispatcher {
    private final ExecutionEngine interpreter;
    private final LambdaSupport lambdaSupport;

    HostClassDispatcher(ExecutionEngine interpreter, LambdaSupport lambdaSupport) {
        this.interpreter = interpreter;
        this.lambdaSupport = lambdaSupport;
    }

    Object invokeClassMethod(Class<?> clazz, String methodName, List<Object> args) {
        try {
            switch (methodName) {
                case "forName": {
                    String className = (String) args.get(0);
                    // Script classes are not on the host classpath; resolve them from the
                    // interpreter environment first.
                    ScriptClass scriptClass = interpreter.getGlobalEnv().getClass(className);
                    if (scriptClass == null && className.indexOf('$') >= 0) {
                        // accept the JVM binary name of a script nested class
                        scriptClass = interpreter.getGlobalEnv()
                                .getClass(className.replace('$', '.'));
                    }
                    if (scriptClass != null) {
                        return scriptClass;
                    }
                    return cn.langlang.javanter.runtime.ClassLoading.loadClass(className);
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
                    Class<?>[] paramTypes = ReflectionSupport.extractParamTypes(args, 1);
                    return clazz.getMethod(methodNameArg, paramTypes);
                case "getDeclaredMethod":
                    String declaredMethodName = (String) args.get(0);
                    Class<?>[] declaredParamTypes = ReflectionSupport.extractParamTypes(args, 1);
                    return clazz.getDeclaredMethod(declaredMethodName, declaredParamTypes);
                case "getField":
                    return clazz.getField((String) args.get(0));
                case "getDeclaredField":
                    return clazz.getDeclaredField((String) args.get(0));
                case "getConstructor":
                    return clazz.getConstructor(ReflectionSupport.extractParamTypes(args, 0));
                case "getDeclaredConstructor":
                    return clazz.getDeclaredConstructor(ReflectionSupport.extractParamTypes(args, 0));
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
                    return clazz.getAnnotation(ReflectionSupport.annotationClass(args.get(0)));
                case "getDeclaredAnnotation":
                    return clazz.getDeclaredAnnotation(ReflectionSupport.annotationClass(args.get(0)));
                case "isAnnotationPresent":
                    return clazz.isAnnotationPresent(ReflectionSupport.annotationClass(args.get(0)));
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
        } catch (RuntimeException e) {
            // Host methods throw real runtime exceptions (NumberFormatException, ...);
            // re-wrapping them here made `catch (NumberFormatException)` miss.
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Reflection error: " + e.getMessage(), e);
        }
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
                ReflectionMatcher.findBestMatch(clazz, methodName, effectiveArgs, true, lambdaSupport.argumentConverter());
        if (bestMatch != null) {
            if (!java.lang.reflect.Modifier.isStatic(bestMatch.getModifiers())) {
                throw new RuntimeException("Method '" + methodName + "' is not static on "
                        + clazz.getName());
            }
            return ReflectionInvoker.invokeStaticMethod(bestMatch, effectiveArgs, lambdaSupport.argumentConverter());
        }

        throw new RuntimeException("Static method not found: " + clazz.getName() + "." + methodName);
    }
}
