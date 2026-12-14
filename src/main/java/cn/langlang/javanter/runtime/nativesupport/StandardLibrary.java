package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;
import java.lang.reflect.*;

/** Dispatch host operations through the same reflection and overload selection paths. */
public final class StandardLibrary {
    private final NativeMethodRegistry methodRegistry = new NativeMethodRegistry();
    private final LambdaSupport lambdaSupport;
    private final ThreadFactory threadFactory;
    private final ReflectionMemberDispatcher reflectionMembers;

    public StandardLibrary(ExecutionEngine interpreter) {
        lambdaSupport = new LambdaSupport(interpreter);
        threadFactory = new ThreadFactory(interpreter);
        reflectionMembers = new ReflectionMemberDispatcher(interpreter, lambdaSupport);
        new NativeMethodRegistrar(methodRegistry, lambdaSupport).registerAll();
    }

    public void initializeStandardClasses(Environment env) {
        env.defineVariable("out", System.out);
        env.defineVariable("err", System.err);
        env.defineVariable("System", System.class);
        env.defineVariable("Math", Math.class);
    }

    public Object invokeMethod(Object target, String methodName, List<Object> args) {
        if (target == null) throw new NullPointerException("Cannot call " + methodName + " on null");
        if (target instanceof RuntimeObject && ((RuntimeObject) target).hasHostObject()) {
            // Script object extending a host class (e.g. anonymous Thread).
            return invokeMethod(((RuntimeObject) target).getHostObject(), methodName, args);
        }

        if (target instanceof Class) {
            return reflectionMembers.invokeClassMethod((Class<?>) target, methodName, args);
        }

        if (target instanceof ScriptClass) {
            return reflectionMembers.invokeScriptClassMethod((ScriptClass) target, methodName, args);
        }

        if (target instanceof ScriptMethod) {
            return reflectionMembers.invokeScriptMethodMethod((ScriptMethod) target, methodName, args);
        }

        if (target instanceof ScriptField) {
            return reflectionMembers.invokeScriptFieldMethod((ScriptField) target, methodName, args);
        }

        if (target instanceof Method) {
            return reflectionMembers.invokeReflectionMethod((Method) target, methodName, args);
        }

        if (target instanceof Field) {
            return reflectionMembers.invokeFieldMethod((Field) target, methodName, args);
        }

        if (target instanceof Constructor) {
            return reflectionMembers.invokeConstructorMethod((Constructor<?>) target, methodName, args);
        }

        Class<?> targetClass = target.getClass();
        NativeMethodRegistry.MethodHandler handler = methodRegistry.find(targetClass, methodName);
        if (handler != null) {
            return handler.invoke(target, methodName, args);
        }

        if (methodName.equals("getClass") && args.isEmpty()) {
            return target.getClass();
        }

        if (methodName.equals("hashCode") && args.isEmpty()) {
            return target.hashCode();
        }

        if (methodName.equals("toString") && args.isEmpty()) {
            return target.toString();
        }

        if (methodName.equals("equals") && args.size() == 1) {
            return target.equals(args.get(0));
        }

        return invokeByReflection(target, methodName, args);
    }

    private Object invokeByReflection(Object target, String methodName, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
        java.lang.reflect.Method bestMatch = ReflectionMatcher.findInstance(
                target.getClass(), methodName, effectiveArgs);
        if (bestMatch != null) {
            return ReflectionInvoker.invokeMethod(target, bestMatch, effectiveArgs, lambdaConverter());
        }
        throw new RuntimeException("Method not found: " + methodName + " on "
                + target.getClass().getName());
    }

    /**
     * Converts script lambdas/method references into host functional interfaces when
     * a reflected call needs them. Reported as an explicit contract to ReflectionInvoker
     * so both paths share the same conversion rules.
     */
    private java.util.function.BiFunction<Object, Class<?>, Object> lambdaConverter() {
        return lambdaSupport.argumentConverter();
    }

    public Object getField(Object target, String fieldName) {
        if (target instanceof RuntimeObject) {
            ScriptField field = ((RuntimeObject) target).getScriptClass().getField(fieldName);
            if (field != null) {
                return ((RuntimeObject) target).getField(fieldName);
            }
        }

        if (target != null && target.getClass().isArray()) {
            if (fieldName.equals("length")) {
                // Covers Object[] as well as primitive arrays such as float[]/short[].
                return java.lang.reflect.Array.getLength(target);
            }
        }

        if (target instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) target;
            return map.get(fieldName);
        }

        // Unknown member access must fail loudly; returning null here made typos and
        // lost nested-type lookups look like valid reads.
        throw new RuntimeException("Field '" + fieldName + "' not found on "
                + (target == null ? "null" : target.getClass().getName()));
    }

    /** Type::new, Type::staticMethod and Type::instanceMethod (first argument is the receiver). */
    public Object invokeTypeReference(Class<?> type, String name, List<Object> args) {
        if (name.equals("new")) {
            if (!type.isArray()) return createObject(type, args);
            if (args.size() != 1 || !(args.get(0) instanceof Number size)) {
                throw new IllegalArgumentException("Array constructor needs one size argument");
            }
            return Array.newInstance(type.getComponentType(), size.intValue());
        }
        Method method = ReflectionMatcher.findStatic(type, name, args);
        if (method != null) return ReflectionInvoker.invokeStaticMethod(method, args, lambdaConverter());
        if (!args.isEmpty() && type.isInstance(args.get(0))) {
            List<Object> tail = args.subList(1, args.size());
            Method instance = ReflectionMatcher.findInstance(type, name, tail);
            if (instance != null) return ReflectionInvoker.invokeMethod(args.get(0), instance, tail, lambdaConverter());
        }
        throw new IllegalArgumentException("Cannot resolve method reference " + type.getName() + "::" + name);
    }

    public Object createObject(Class<?> type, List<Object> args) {
        if (type == Thread.class) {
            return threadFactory.create(args);
        }
        var constructor = ReflectionMatcher.findBestConstructor(type, args, true);
        if (constructor == null) throw new IllegalArgumentException("No matching constructor for class '"
                + type.getName() + "' with " + args.size() + " argument(s)");
        return ReflectionInvoker.invokeConstructor(constructor, args, lambdaConverter());
    }

    /** Converts a script lambda/method reference to a host functional interface object. */
    public Object convertFunctionalArgument(Object value, Class<?>[] interfaces) {
        return lambdaSupport.convertFunctional(value, interfaces);
    }
}
