package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.expression.ClassLiteralExpression;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.LambdaExpression;
import cn.langlang.javanter.ast.expression.MethodReferenceExpression;
import cn.langlang.javanter.ast.statement.BlockStatement;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.exception.ReturnException;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.Callable;
import cn.langlang.javanter.runtime.model.LambdaObject;
import cn.langlang.javanter.runtime.model.MethodReferenceObject;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.*;
import java.util.function.BiFunction;

/**
 * Lambda expression / method reference execution and conversion to host functional
 * interfaces.
 *
 * <p>Extracted from {@code StandardLibrary}, which used to combine method dispatch,
 * reflection bridging, registries, thread creation and lambda conversion in one
 * 1800-line class.</p>
 */
class LambdaSupport {
    private final ExecutionEngine interpreter;
    private final MethodDispatcher dispatcher;

    LambdaSupport(MethodDispatcher dispatcher, ExecutionEngine interpreter) {
        this.dispatcher = dispatcher;
        this.interpreter = interpreter;
    }

    /** Converts script-only values (lambdas/method refs) when a host call needs them. */
    BiFunction<Object, Class<?>, Object> argumentConverter() {
        return (value, targetType) -> {
            if (value instanceof LambdaObject) {
                return convertLambda((LambdaObject) value, targetType);
            }
            if (value instanceof MethodReferenceObject) {
                return convertMethodReference((MethodReferenceObject) value, targetType);
            }
            return value;
        };
    }

    /**
     * Converts a script lambda / method reference to a host object implementing all
     * given interfaces (needed for intersection casts such as
     * {@code (Runnable & Serializable) () -> {}}).
     */
    Object convertFunctional(Object value, Class<?>[] interfaces) {
        if (interfaces == null || interfaces.length == 0) {
            return value;
        }
        if (interfaces.length == 1) {
            if (value instanceof LambdaObject) {
                return convertLambda((LambdaObject) value, interfaces[0]);
            }
            if (value instanceof MethodReferenceObject) {
                return convertMethodReference((MethodReferenceObject) value, interfaces[0]);
            }
            return value;
        }
        Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                interfaces[0].getClassLoader(), interfaces,
                (proxyObject, method, methodArgs) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        switch (method.getName()) {
                            case "toString": return "lambda";
                            case "hashCode": return System.identityHashCode(proxyObject);
                            case "equals": return proxyObject == methodArgs[0];
                            default: return null;
                        }
                    }
                    List<Object> callArgs = methodArgs != null
                            ? Arrays.asList(methodArgs) : new ArrayList<>();
                    if (value instanceof LambdaObject) {
                        return invoke((LambdaObject) value, callArgs);
                    }
                    return invokeMethodReference((MethodReferenceObject) value, callArgs);
                });
        return proxy;
    }

    Object invoke(LambdaObject lambda, List<Object> args) {
        LambdaExpression lambdaExpr = lambda.getLambda();
        Environment closureEnv = lambda.getClosureEnv();
        Environment previous = interpreter.getCurrentEnv();
        Environment newEnv = new Environment(closureEnv);
        interpreter.setCurrentEnv(newEnv);

        try {
            List<LambdaExpression.LambdaParameter> params = lambdaExpr.getParameters();
            for (int i = 0; i < args.size() && i < params.size(); i++) {
                newEnv.defineVariable(params.get(i).getName(), args.get(i));
            }

            ASTNode body = lambdaExpr.getBody();
            if (body instanceof Expression) {
                return interpreter.evaluateExpression((Expression) body);
            } else if (body instanceof BlockStatement) {
                try {
                    interpreter.executeStatement((BlockStatement) body);
                    return null;
                } catch (ReturnException e) {
                    return e.getValue();
                }
            }
        } finally {
            interpreter.setCurrentEnv(previous);
        }

        return null;
    }

    /**
     * Invokes any callable value the interpreter may hold: script lambdas, method
     * references and already-converted host functional interfaces.
     *
     * <p>Native collection/stream handlers previously accepted only
     * {@link LambdaObject}, so {@code list.forEach(System.out::println)} silently did
     * nothing. Going through this single entry point makes every callable form work.
     * Returns {@code null} when the value is not callable.</p>
     */
    @SuppressWarnings("unchecked")
    Object invokeCallable(Object function, List<Object> args) {
        if (function instanceof LambdaObject) {
            return invoke((LambdaObject) function, args);
        }
        if (function instanceof MethodReferenceObject) {
            return invokeMethodReference((MethodReferenceObject) function, args);
        }
        if (function instanceof java.util.function.Function) {
            return ((java.util.function.Function<Object, Object>) function)
                    .apply(args.isEmpty() ? null : args.get(0));
        }
        if (function instanceof java.util.function.Consumer) {
            ((java.util.function.Consumer<Object>) function).accept(args.isEmpty() ? null : args.get(0));
            return null;
        }
        if (function instanceof java.util.function.Supplier) {
            return ((java.util.function.Supplier<Object>) function).get();
        }
        if (function instanceof java.util.function.Predicate) {
            return ((java.util.function.Predicate<Object>) function)
                    .test(args.isEmpty() ? null : args.get(0));
        }
        if (function instanceof java.util.function.BiFunction) {
            return ((java.util.function.BiFunction<Object, Object, Object>) function)
                    .apply(args.isEmpty() ? null : args.get(0), args.size() > 1 ? args.get(1) : null);
        }
        if (function instanceof Callable) {
            return ((Callable) function).call(interpreter, function, args);
        }
        return null;
    }

    Object invokeMethodReference(MethodReferenceObject methodRefObj, List<Object> args) {
        MethodReferenceExpression methodRef = methodRefObj.getMethodRef();
        Expression targetExpr = methodRef.getTarget();
        String methodName = methodRef.getMethodName();

        if (methodName.equals("new")) {
            if (targetExpr instanceof ClassLiteralExpression) {
                cn.langlang.javanter.ast.type.Type type = ((ClassLiteralExpression) targetExpr).getType();
                if (type.getArrayDimensions() > 0 || type.getName().equals("int") ||
                    type.getName().equals("long") || type.getName().equals("double")) {
                    int size = args.isEmpty() ? 0 : ((Number) args.get(0)).intValue();
                    return createArray(type, size);
                }
            }
        }

        if (targetExpr != null) {
            Object targetObj = interpreter.evaluateExpression(targetExpr);
            if (targetObj instanceof ScriptClass) {
                ScriptClass scriptClass = (ScriptClass) targetObj;
                if ("new".equals(methodName)) {
                    return interpreter.instantiate(scriptClass, args);
                }
                ScriptMethod method = scriptClass.getMethod(methodName, args);
                if (method != null && method.isStatic()) {
                    return interpreter.invokeMethod(null, method, args);
                }
            }
            if (targetObj instanceof RuntimeObject) {
                RuntimeObject runtimeObj = (RuntimeObject) targetObj;
                ScriptMethod method = runtimeObj.getScriptClass().getMethod(methodName, args);
                if (method != null) {
                    return interpreter.invokeMethod(runtimeObj, method, args);
                }
            }
            if (targetObj instanceof Class) {
                return invokeHostMethodReference((Class<?>) targetObj, methodName, args);
            }
            return dispatcher.invokeMethod(targetObj, methodName, args);
        }

        return null;
    }

    /**
     * Method references whose target is a type: constructor references
     * ({@code ArrayList::new}), static references ({@code Math::abs}) and unbound
     * instance references ({@code String::compareTo}, where the first call argument is
     * the receiver).
     */
    private Object invokeHostMethodReference(Class<?> clazz, String methodName, List<Object> args) {
        if ("new".equals(methodName)) {
            java.lang.reflect.Constructor<?> constructor =
                    ReflectionMatcher.findBestConstructor(clazz, args, argumentConverter());
            if (constructor == null) {
                throw new RuntimeException("No matching constructor for " + clazz.getName());
            }
            return ReflectionInvoker.invokeConstructor(constructor, args, argumentConverter());
        }

        // Static method reference.
        java.lang.reflect.Method staticMethod = ReflectionMatcher.findBestMatch(
                clazz, methodName, args, true, argumentConverter());
        if (staticMethod != null && java.lang.reflect.Modifier.isStatic(staticMethod.getModifiers())) {
            return ReflectionInvoker.invokeStaticMethod(staticMethod, args, argumentConverter());
        }

        // Unbound instance method reference: first argument is the receiver.
        if (!args.isEmpty()) {
            List<Object> receiverArgs = new ArrayList<>(args.subList(1, args.size()));
            java.lang.reflect.Method instanceMethod = ReflectionMatcher.findBestMatch(
                    clazz, methodName, receiverArgs, true, argumentConverter());
            if (instanceMethod != null && !java.lang.reflect.Modifier.isStatic(instanceMethod.getModifiers())) {
                return ReflectionInvoker.invokeMethod(args.get(0), instanceMethod, receiverArgs,
                        argumentConverter());
            }
        }

        throw new RuntimeException("Cannot resolve method reference " + clazz.getName()
                + "::" + methodName);
    }

    private Object createArray(cn.langlang.javanter.ast.type.Type type, int size) {
        String typeName = type.getName();
        int dims = type.getArrayDimensions();

        if (dims > 1 || typeName.equals("int")) return new int[size];
        if (typeName.equals("long")) return new long[size];
        if (typeName.equals("double")) return new double[size];
        if (typeName.equals("float")) return new float[size];
        if (typeName.equals("boolean")) return new boolean[size];
        if (typeName.equals("char")) return new char[size];
        if (typeName.equals("byte")) return new byte[size];
        if (typeName.equals("short")) return new short[size];
        return new Object[size];
    }

    Object convertLambda(LambdaObject lambda, Class<?> functionalInterface) {
        // Exact-type checks: subtypes such as UnaryOperator (a Function) or
        // IntConsumer (not a Consumer) must be handled by the generic proxy below,
        // otherwise the converted object is not assignable to the parameter type.
        if (functionalInterface == java.util.function.Supplier.class) {
            return (java.util.function.Supplier<Object>) () -> {
                return invoke(lambda, new ArrayList<>());
            };
        } else if (functionalInterface == java.util.function.Consumer.class) {
            return (java.util.function.Consumer<Object>) (arg) -> {
                invoke(lambda, Arrays.asList(arg));
            };
        } else if (functionalInterface == java.util.function.Function.class) {
            return (java.util.function.Function<Object, Object>) (arg) -> {
                return invoke(lambda, Arrays.asList(arg));
            };
        } else if (functionalInterface == java.util.function.Predicate.class) {
            return (java.util.function.Predicate<Object>) (arg) -> {
                Object result = invoke(lambda, Arrays.asList(arg));
                return interpreter.toBoolean(result);
            };
        } else if (functionalInterface == java.util.function.BiFunction.class) {
            return (java.util.function.BiFunction<Object, Object, Object>) (a, b) -> {
                return invoke(lambda, Arrays.asList(a, b));
            };
        } else if (functionalInterface == java.util.function.BiConsumer.class) {
            return (java.util.function.BiConsumer<Object, Object>) (a, b) -> {
                invoke(lambda, Arrays.asList(a, b));
            };
        } else if (functionalInterface == Runnable.class) {
            return (Runnable) () -> {
                invoke(lambda, new ArrayList<>());
            };
        } else if (functionalInterface.isInterface()) {
            // Generic functional interface (e.g. Comparator): use a dynamic proxy that
            // forwards the abstract method to the script lambda.
            java.lang.reflect.Method abstractMethod = findSingleAbstractMethod(functionalInterface);
            if (abstractMethod != null) {
                return java.lang.reflect.Proxy.newProxyInstance(
                        functionalInterface.getClassLoader(),
                        new Class<?>[]{functionalInterface},
                        (proxy, method, methodArgs) -> {
                            if (method.getDeclaringClass() == Object.class) {
                                switch (method.getName()) {
                                    case "toString": return "lambda";
                                    case "hashCode": return System.identityHashCode(proxy);
                                    case "equals": return proxy == methodArgs[0];
                                    default: return null;
                                }
                            }
                            return invoke(lambda, methodArgs != null
                                    ? Arrays.asList(methodArgs) : new ArrayList<>());
                        });
            }
        }
        return lambda;
    }

    /**
     * Finds the single abstract method of a functional interface (excluding
     * Object-inherited methods). Returns null if the interface is not functional.
     */
    private java.lang.reflect.Method findSingleAbstractMethod(Class<?> functionalInterface) {
        java.lang.reflect.Method found = null;
        int abstractCount = 0;
        for (java.lang.reflect.Method method : functionalInterface.getMethods()) {
            if (method.isDefault() || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            if (isObjectMethod(method)) {
                continue;
            }
            abstractCount++;
            found = method;
        }
        return abstractCount == 1 ? found : null;
    }

    private boolean isObjectMethod(java.lang.reflect.Method method) {
        if (method.getDeclaringClass() == Object.class) {
            return true;
        }
        // Functional interfaces may re-declare the public Object methods (Comparator
        // re-declares equals); they must not count as abstract members.
        try {
            Object.class.getMethod(method.getName(), method.getParameterTypes());
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    Object convertMethodReference(MethodReferenceObject methodRef, Class<?> functionalInterface) {
        if (functionalInterface == java.util.function.Supplier.class) {
            return (java.util.function.Supplier<Object>) () -> {
                return invokeMethodReference(methodRef, new ArrayList<>());
            };
        } else if (functionalInterface == java.util.function.Consumer.class) {
            return (java.util.function.Consumer<Object>) (arg) -> {
                invokeMethodReference(methodRef, Arrays.asList(arg));
            };
        } else if (functionalInterface == java.util.function.Function.class) {
            return (java.util.function.Function<Object, Object>) (arg) -> {
                return invokeMethodReference(methodRef, Arrays.asList(arg));
            };
        } else if (functionalInterface.isInterface()) {
            java.lang.reflect.Method abstractMethod = findSingleAbstractMethod(functionalInterface);
            if (abstractMethod != null) {
                return java.lang.reflect.Proxy.newProxyInstance(
                        functionalInterface.getClassLoader(),
                        new Class<?>[]{functionalInterface},
                        (proxy, method, methodArgs) -> {
                            if (method.getDeclaringClass() == Object.class) {
                                switch (method.getName()) {
                                    case "toString": return "methodReference";
                                    case "hashCode": return System.identityHashCode(proxy);
                                    case "equals": return proxy == methodArgs[0];
                                    default: return null;
                                }
                            }
                            return invokeMethodReference(methodRef, methodArgs != null
                                    ? Arrays.asList(methodArgs) : new ArrayList<>());
                        });
            }
        }
        return methodRef;
    }

}
