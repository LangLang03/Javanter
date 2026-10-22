package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import java.lang.reflect.*;

public class StandardLibrary {
    private static final int METHOD_MATCH_EXACT_TYPE = 10;
    private static final int METHOD_MATCH_PRIMITIVE = 5;
    private static final int METHOD_MATCH_COMPATIBLE = 1;

    private final ExecutionEngine interpreter;
    private final Map<String, ScriptClass> standardClasses;
    private final NativeMethodRegistry methodRegistry;
    private final ConstructorRegistry constructorRegistry;
    private final StaticImportRegistry staticImportRegistry;
    private final LambdaSupport lambdaSupport;
    private final NativeMethodRegistrar methodRegistrar;
    private final ThreadFactory threadFactory;
    private final HostObjectFactory hostObjectFactory;
    private final ReflectionMemberDispatcher reflectionMembers;

    public StandardLibrary(ExecutionEngine interpreter) {
        this.interpreter = interpreter;
        this.standardClasses = new HashMap<>();
        this.methodRegistry = new NativeMethodRegistry();
        this.constructorRegistry = new ConstructorRegistry();
        this.staticImportRegistry = new StaticImportRegistry();
        this.lambdaSupport = new LambdaSupport(this::invokeMethod, interpreter);
        this.methodRegistrar = new NativeMethodRegistrar(methodRegistry, lambdaSupport);
        this.threadFactory = new ThreadFactory(interpreter, lambdaSupport);
        this.hostObjectFactory = new HostObjectFactory(lambdaSupport);
        this.reflectionMembers = new ReflectionMemberDispatcher(interpreter, lambdaSupport);

        initializeRegistries();
    }

    private void initializeRegistries() {
        staticImportRegistry.registerMathFunctions();
        staticImportRegistry.registerSystemMembers();
        staticImportRegistry.registerClass("Math", Math.class);
        staticImportRegistry.registerClass("System", System.class);

        methodRegistrar.registerAll();
    }

    public void initializeStandardClasses(Environment env) {
        initializeSystem(env);
        initializeMath(env);
        initializeCollections(env);
        initializeString(env);
        initializeIO(env);
    }

    private void initializeSystem(Environment env) {
        env.defineVariable("out", System.out);
        env.defineVariable("err", System.err);
        env.defineVariable("System", new SystemHolder());
    }

    private void initializeMath(Environment env) {
        Map<String, Object> mathMethods = new HashMap<>();
        mathMethods.put("abs", (java.util.function.Function<Object, Object>) arg -> {
            if (arg instanceof Integer) return Math.abs((Integer) arg);
            if (arg instanceof Long) return Math.abs((Long) arg);
            if (arg instanceof Double) return Math.abs((Double) arg);
            if (arg instanceof Float) return Math.abs((Float) arg);
            return Math.abs(((Number) arg).doubleValue());
        });
        mathMethods.put("max", (java.util.function.BiFunction<Object, Object, Object>) (a, b) -> {
            if (a instanceof Integer && b instanceof Integer) return Math.max((Integer) a, (Integer) b);
            if (a instanceof Long && b instanceof Long) return Math.max((Long) a, (Long) b);
            return Math.max(((Number) a).doubleValue(), ((Number) b).doubleValue());
        });
        mathMethods.put("min", (java.util.function.BiFunction<Object, Object, Object>) (a, b) -> {
            if (a instanceof Integer && b instanceof Integer) return Math.min((Integer) a, (Integer) b);
            if (a instanceof Long && b instanceof Long) return Math.min((Long) a, (Long) b);
            return Math.min(((Number) a).doubleValue(), ((Number) b).doubleValue());
        });
        mathMethods.put("sqrt", (java.util.function.Function<Object, Object>) arg -> Math.sqrt(((Number) arg).doubleValue()));
        mathMethods.put("pow", (java.util.function.BiFunction<Object, Object, Object>) (a, b) -> Math.pow(((Number) a).doubleValue(), ((Number) b).doubleValue()));
        mathMethods.put("sin", (java.util.function.Function<Object, Object>) arg -> Math.sin(((Number) arg).doubleValue()));
        mathMethods.put("cos", (java.util.function.Function<Object, Object>) arg -> Math.cos(((Number) arg).doubleValue()));
        mathMethods.put("tan", (java.util.function.Function<Object, Object>) arg -> Math.tan(((Number) arg).doubleValue()));
        mathMethods.put("log", (java.util.function.Function<Object, Object>) arg -> Math.log(((Number) arg).doubleValue()));
        mathMethods.put("exp", (java.util.function.Function<Object, Object>) arg -> Math.exp(((Number) arg).doubleValue()));
        mathMethods.put("floor", (java.util.function.Function<Object, Object>) arg -> Math.floor(((Number) arg).doubleValue()));
        mathMethods.put("ceil", (java.util.function.Function<Object, Object>) arg -> Math.ceil(((Number) arg).doubleValue()));
        mathMethods.put("round", (java.util.function.Function<Object, Object>) arg -> Math.round(((Number) arg).doubleValue()));
        mathMethods.put("random", (java.util.function.Supplier<Double>) Math::random);
        mathMethods.put("PI", Math.PI);
        mathMethods.put("E", Math.E);
        env.defineVariable("Math", mathMethods);
    }

    private void initializeCollections(Environment env) {
    }

    private void initializeString(Environment env) {
    }

    private void initializeIO(Environment env) {
    }

    public Object invokeMethod(Object target, String methodName, List<Object> args) {
        if (target instanceof StaticMethodHolder) {
            return ((StaticMethodHolder) target).invoke(args);
        }

        if (target instanceof StaticImportRegistry.StaticMethodHolder) {
            return ((StaticImportRegistry.StaticMethodHolder) target).invoke(args);
        }

        if (target instanceof SystemHolder) {
            return ((SystemHolder) target).invokeMethod(methodName, args);
        }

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
        NativeMethodRegistry.MethodHandler handler = findMethodHandler(targetClass, methodName);
        if (handler != null) {
            return handler.invoke(target, methodName, args);
        }

        if (target instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) target;
            Object methodValue = map.get(methodName);
            if (methodValue != null) {
                if (methodValue instanceof java.util.function.Function) {
                    return ((java.util.function.Function) methodValue).apply(args.get(0));
                } else if (methodValue instanceof java.util.function.BiFunction) {
                    return ((java.util.function.BiFunction) methodValue).apply(args.get(0), args.get(1));
                } else if (methodValue instanceof java.util.function.Supplier) {
                    return ((java.util.function.Supplier) methodValue).get();
                }
            }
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

    private NativeMethodRegistry.MethodHandler findMethodHandler(Class<?> targetClass, String methodName) {
        NativeMethodRegistry.MethodHandler handler = methodRegistry.getMethodHandler(targetClass, methodName);
        if (handler != null) {
            return handler;
        }

        // Deterministic resolution order: exact class, then superclasses, then
        // interfaces, then any remaining assignable registration (sorted by name so
        // the result never depends on HashMap iteration order).
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            handler = handlerForRegisteredType(current, methodName);
            if (handler != null) {
                return handler;
            }
        }

        List<Class<?>> interfaces = new ArrayList<>();
        collectAllInterfaces(targetClass, interfaces, new HashSet<>());
        for (Class<?> iface : interfaces) {
            handler = handlerForRegisteredType(iface, methodName);
            if (handler != null) {
                return handler;
            }
        }

        List<Class<?>> registeredTypes = new ArrayList<>(methodRegistry.getMethodRegistry().keySet());
        registeredTypes.sort(Comparator.comparing(Class::getName));
        for (Class<?> registeredType : registeredTypes) {
            if (registeredType.isAssignableFrom(targetClass)) {
                handler = methodRegistry.getMethodRegistry().get(registeredType).get(methodName);
                if (handler != null) {
                    return handler;
                }
            }
        }

        return null;
    }

    private NativeMethodRegistry.MethodHandler handlerForRegisteredType(Class<?> type, String methodName) {
        Map<String, NativeMethodRegistry.MethodHandler> handlers =
                methodRegistry.getMethodRegistry().get(type);
        return handlers != null ? handlers.get(methodName) : null;
    }

    private Object invokeByReflection(Object target, String methodName, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
        java.lang.reflect.Method bestMatch = ReflectionMatcher.findBestMatch(
                target.getClass(), methodName, effectiveArgs, true, lambdaConverter());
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

    private void safeSetAccessible(java.lang.reflect.AccessibleObject accessibleObject) {
        try {
            if (!accessibleObject.isAccessible()) {
                accessibleObject.setAccessible(true);
            }
        } catch (RuntimeException e) {
            // JDK 9+ module access restrictions: public members of exported packages
            // remain invokable, so ignore and let the invocation decide.
        }
    }

    private void collectAllInterfaces(Class<?> clazz, List<Class<?>> interfaces, Set<Class<?>> visited) {
        if (clazz == null || visited.contains(clazz)) {
            return;
        }
        visited.add(clazz);

        for (Class<?> iface : clazz.getInterfaces()) {
            if (!interfaces.contains(iface)) {
                interfaces.add(iface);
                collectAllInterfaces(iface, interfaces, visited);
            }
        }

        collectAllInterfaces(clazz.getSuperclass(), interfaces, visited);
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

        if (target instanceof Object[]) {
            if (fieldName.equals("length")) {
                return ((Object[]) target).length;
            }
        }

        if (target instanceof byte[]) {
            if (fieldName.equals("length")) {
                return ((byte[]) target).length;
            }
        }

        if (target instanceof int[]) {
            if (fieldName.equals("length")) {
                return ((int[]) target).length;
            }
        }

        if (target instanceof long[]) {
            if (fieldName.equals("length")) {
                return ((long[]) target).length;
            }
        }

        if (target instanceof double[]) {
            if (fieldName.equals("length")) {
                return ((double[]) target).length;
            }
        }

        if (target instanceof char[]) {
            if (fieldName.equals("length")) {
                return ((char[]) target).length;
            }
        }

        if (target instanceof boolean[]) {
            if (fieldName.equals("length")) {
                return ((boolean[]) target).length;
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

    /**
     * Executes a method reference value directly (binding-free invocation path).
     * Kept here so both direct calls and host functional-interface conversion use one
     * implementation.
     */
    public Object invokeMethodReference(
            cn.langlang.javanter.ast.expression.MethodReferenceExpression methodRef,
            List<Object> args) {
        return lambdaSupport.invokeMethodReference(
                new cn.langlang.javanter.runtime.model.MethodReferenceObject(
                        methodRef, interpreter.getCurrentEnv()),
                args != null ? args : new ArrayList<>());
    }

    public Object createObject(Class<?> type, List<Object> args) {
        if (type == Thread.class) {
            return threadFactory.create(args);
        }
        Function<List<Object>, Object> constructor =
                constructorRegistry.getConstructor(type.getName());
        if (constructor == null) {
            constructor = constructorRegistry.getConstructor(type.getSimpleName());
        }
        if (constructor != null) {
            Object result = constructor.apply(args);
            if (result != null) {
                return result;
            }
        }
        return hostObjectFactory.createByReflection(type, args);
    }

    /** Converts a script lambda/method reference to a host functional interface object. */
    public Object convertFunctionalArgument(Object value, Class<?>[] interfaces) {
        return lambdaSupport.convertFunctional(value, interfaces);
    }

    public ScriptClass getStandardClass(String name) {
        return standardClasses.get(name);
    }

    public Object resolveStaticImport(String name) {
        return staticImportRegistry.resolve(name);
    }

    public StaticImportRegistry getStaticImportRegistry() {
        return staticImportRegistry;
    }

    public static class SystemHolder {
        public Object getField(String name) {
            if (name.equals("out")) return System.out;
            if (name.equals("err")) return System.err;
            if (name.equals("in")) return System.in;
            return null;
        }

        public Object invokeMethod(String methodName, List<Object> args) {
            if (methodName.equals("currentTimeMillis")) {
                return System.currentTimeMillis();
            }
            if (methodName.equals("nanoTime")) {
                return System.nanoTime();
            }
            if (methodName.equals("exit")) {
                System.exit(((Number) args.get(0)).intValue());
                return null;
            }
            if (methodName.equals("gc")) {
                System.gc();
                return null;
            }
            return null;
        }
    }

    public class StaticMethodHolder {
        private final String methodName;

        public StaticMethodHolder(String methodName) {
            this.methodName = methodName;
        }

        public Object invoke(List<Object> args) {
            return invokeStaticMethod(methodName, args);
        }
    }

    private Object invokeStaticMethod(String methodName, List<Object> args) {
        try {
            switch (methodName) {
                case "sqrt":
                    return Math.sqrt(((Number) args.get(0)).doubleValue());
                case "pow":
                    return Math.pow(((Number) args.get(0)).doubleValue(),
                                   ((Number) args.get(1)).doubleValue());
                case "abs":
                    Object arg = args.get(0);
                    if (arg instanceof Integer) return Math.abs((Integer) arg);
                    if (arg instanceof Long) return Math.abs((Long) arg);
                    if (arg instanceof Double) return Math.abs((Double) arg);
                    if (arg instanceof Float) return Math.abs((Float) arg);
                    return Math.abs(((Number) arg).doubleValue());
                case "max":
                    Object a = args.get(0);
                    Object b = args.get(1);
                    if (a instanceof Integer && b instanceof Integer)
                        return Math.max((Integer) a, (Integer) b);
                    return Math.max(((Number) a).doubleValue(), ((Number) b).doubleValue());
                case "min":
                    Object minA = args.get(0);
                    Object minB = args.get(1);
                    if (minA instanceof Integer && minB instanceof Integer)
                        return Math.min((Integer) minA, (Integer) minB);
                    return Math.min(((Number) minA).doubleValue(), ((Number) minB).doubleValue());
                case "sin":
                    return Math.sin(((Number) args.get(0)).doubleValue());
                case "cos":
                    return Math.cos(((Number) args.get(0)).doubleValue());
                case "tan":
                    return Math.tan(((Number) args.get(0)).doubleValue());
                case "log":
                    return Math.log(((Number) args.get(0)).doubleValue());
                case "exp":
                    return Math.exp(((Number) args.get(0)).doubleValue());
                case "floor":
                    return Math.floor(((Number) args.get(0)).doubleValue());
                case "ceil":
                    return Math.ceil(((Number) args.get(0)).doubleValue());
                case "round":
                    return Math.round(((Number) args.get(0)).doubleValue());
                case "random":
                    return Math.random();
                default:
                    return null;
            }
        } catch (Exception e) {
            throw new RuntimeException("Static method error: " + e.getMessage(), e);
        }
    }


}
