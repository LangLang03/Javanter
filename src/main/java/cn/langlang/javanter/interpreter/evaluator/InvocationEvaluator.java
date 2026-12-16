package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.statement.Statement;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.interpreter.ImportedMethod;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.exception.ControlFlow;
import cn.langlang.javanter.runtime.exception.ReturnException;
import cn.langlang.javanter.runtime.model.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Binds receivers at the call site and dispatches direct calls and captured references. */
record InvocationEvaluator(Interpreter engine) {
    Object evaluate(MethodInvocationExpression node) {
        var target = node.getTarget();
        Object receiver = target == null ? null : engine.evaluateExpression(target);
        if (node.getArguments().size() == 1) {
            Object arg = engine.evaluateExpression(node.getArguments().get(0));
            String name = node.getMethodName();
            var binding = engine.binding(node);
            if (binding != null) {
                var scope = engine.getCurrentEnv();
                Object value = target == null ? scope.getThisObject() : receiver;
                ScriptClass type = value instanceof RuntimeObject instance ? instance.getScriptClass()
                        : value instanceof ScriptClass cls ? cls : target == null ? scope.getCurrentClass() : null;
                if (type != null) {
                    var method = binding.resolve(type);
                    if (method != null && (method.isStatic() || value instanceof RuntimeObject)) {
                        return invokeUnary(value, type, method, arg, scope);
                    }
                }
            }
            var args = Collections.singletonList(arg);
            if (target == null) return implicit(name, args);
            if (receiver == null) throw new NullPointerException("Cannot call " + name + " on null");
            return dispatch(receiver, name, args);
        }
        var args = arguments(node.getArguments());
        String name = node.getMethodName();
        var binding = engine.binding(node);
        if (binding!=null) {
            var scope = engine.getCurrentEnv();
            Object value = target==null ? scope.getThisObject() : receiver;
            ScriptClass type = value instanceof RuntimeObject instance ? instance.getScriptClass()
                    : value instanceof ScriptClass cls ? cls : target==null ? scope.getCurrentClass() : null;
            if (type!=null) {
                var method = binding.resolve(type);
                if (method!=null && (method.isStatic() || value instanceof RuntimeObject)) return invoke(value,type,method,args,scope);
            }
        }
        if (target == null) return implicit(name, args);
        if (receiver == null) throw new NullPointerException("Cannot call " + name + " on null");
        return dispatch(receiver, name, args);
    }

    List<Object> arguments(List<Expression> expressions) {
        if (expressions.isEmpty()) return Collections.emptyList();
        if (expressions.size() == 1) return Collections.singletonList(engine.evaluateExpression(expressions.get(0)));
        var args = new ArrayList<>(expressions.size());
        for (var expression : expressions) args.add(engine.evaluateExpression(expression));
        return args;
    }

    ScriptFunction lambda(LambdaExpression node) {
        var closure = engine.getCurrentEnv().capture();
        return args -> {
            var locals = closure.push();
            var params = node.getParameters();
            if (args.size() != params.size()) {
                throw new IllegalArgumentException("Lambda expected " + params.size() + " arguments, got " + args.size());
            }
            for (int i = 0; i < params.size(); i++) locals.defineVariable(params.get(i).getName(), args.get(i));
            return engine.inScope(locals, () -> {
                try {
                    if (node.getBody() instanceof Expression expr) return engine.evaluateExpression(expr);
                    engine.executeStatement((Statement) node.getBody());
                    return null;
                } catch (ReturnException result) {
                    return result.getValue();
                } catch (ControlFlow invalid) {
                    throw engine.createException(invalid.invalidTransfer());
                }
            });
        };
    }

    ScriptFunction reference(MethodReferenceExpression node) {
        Object receiver = Objects.requireNonNull(engine.evaluateExpression(node.getTarget()),
                "Cannot bind a method reference to null");
        String name = node.getMethodName();
        // Only the lexical access context travels with a reference, never a live variable lookup.
        var caller = engine.getCurrentEnv().getCurrentClass();
        var scope = engine.getGlobalEnv().push();
        scope.setCurrentClass(caller);
        return args -> engine.inScope(scope, () -> invokeReference(receiver, name, args));
    }

    private Object invokeReference(Object receiver, String name, List<Object> args) {
        if (receiver instanceof Class<?> host) return engine.getStdLib().invokeTypeReference(host, name, args);
        if (receiver instanceof ScriptClass type) {
            if (name.equals("new")) return engine.instantiate(type, args);
            var method = type.getMethod(name, args);
            if (method != null && method.isStatic()) return invoke(null, type, method, args);
            if (args.isEmpty() || !type.isInstance(args.get(0))) {
                throw new IllegalArgumentException("Missing receiver for " + type.getName() + "::" + name);
            }
            return dispatch(args.get(0), name, args.subList(1, args.size()));
        }
        return dispatch(receiver, name, args);
    }

    private Object implicit(String name, List<Object> args) {
        var env = engine.getCurrentEnv();
        for (var type = env.getCurrentClass(); type != null; type = type.getEnclosingClass()) {
            var method = type.getMethod(name, args);
            if (method == null) continue;
            if (method.isStatic()) return invoke(null, type, method, args);
            var self = env.getThisObject();
            if (self == null) {
                throw new IllegalArgumentException("Cannot call instance method '" + name + "' from static context");
            }
            // Reuse the lexical lookup only for the exact receiver. Subclasses may override it.
            if (self.getClass() == RuntimeObject.class && self.getScriptClass() == type && !name.equals("this")) {
                return dispatchInstance(self, name, args, method);
            }
            return dispatch(self, name, args);
        }
        var variable = env.resolve(name);
        Object value = variable == null ? ImportedMethod.implicit(name) : variable.get();
        if (value instanceof ImportedMethod imported) {
            return engine.getStdLib().invokeMethod(imported.owner(), imported.name(), args);
        }
        if (value instanceof Callable function) return function.call(engine, null, args);
        if (env.getThisObject() != null) return dispatch(env.getThisObject(), name, args);
        throw new IllegalArgumentException("Method not found: " + name);
    }

    private Object dispatch(Object target, String name, List<Object> args) {
        if (target instanceof SuperObject && name.equals("super") || target instanceof RuntimeObject && name.equals("this")) {
            throw new IllegalArgumentException("Constructor invocation '" + name
                    + "(...)' must be the first statement of a constructor");
        }
        // ScriptMethod is callable too, but its members belong to the reflection bridge.
        if (target instanceof Callable function && !(target instanceof ScriptMethod)) {
            return function.call(engine, target, args);
        }
        if (target instanceof ScriptClass type) {
            var method = type.getMethod(name, args);
            if (method != null) {
                if (!method.isStatic()) throw new IllegalArgumentException("Cannot call non-static method '" + name
                        + "' from class '" + type.getName() + "'");
                return invoke(null, type, method, args);
            }
        } else if (target instanceof RuntimeObject object) {
            return dispatchInstance(object, name, args, null);
        } else if (target instanceof InterfaceSuperObject parent) {
            var type = parent.getInterfaceClass();
            var method = type.getMethod(name, args);
            if (method != null && method.isDefault()) return invoke(parent.getThisObject(), type, method, args);
        } else if (target instanceof SuperObject parent) {
            var type = parent.getSuperClass();
            var method = type.getMethod(name, args);
            if (method != null) return invoke(parent.getTarget(), type, method, args);
        }
        return engine.getStdLib().invokeMethod(target, name, args);
    }

    private Object dispatchInstance(RuntimeObject object, String name, List<Object> args, ScriptMethod method) {
        var type = object.getScriptClass();
        if (args.isEmpty() && name.equals("getClass")) return type;
        if (args.isEmpty() && name.equals("getDeclaringClass")) {
            if (type instanceof ScriptEnum) return type;
            if (type.getSuperClass() instanceof ScriptEnum parent) return parent;
        }
        if (method == null) method = type.getMethod(name, args);
        if (method == null) method = defaultMethod(type, name, args);
        if (method != null) return invoke(object, type, method, args);
        return engine.getStdLib().invokeMethod(object, name, args);
    }

    private Object invoke(Object target, ScriptClass type, ScriptMethod method, List<Object> args) {
        return invoke(target, type, method, args, engine.getCurrentEnv());
    }

    private Object invoke(Object target, ScriptClass type, ScriptMethod method, List<Object> args, Environment scope) {
        AccessController.checkMethodAccess(method, type, scope);
        if (method.isStatic()) {
            engine.initializeClass(method.getDeclaringClass() == null ? type : method.getDeclaringClass());
            target = null;
        }
        return engine.invokeMethod(target, method, args);
    }

    private Object invokeUnary(Object target, ScriptClass type, ScriptMethod method, Object arg, Environment scope) {
        AccessController.checkMethodAccess(method, type, scope);
        if (method.isStatic()) {
            engine.initializeClass(method.getDeclaringClass() == null ? type : method.getDeclaringClass());
            target = null;
        }
        return engine.invokeMethod(target, method, arg);
    }

    private static ScriptMethod defaultMethod(ScriptClass type, String name, List<Object> args) {
        if (type == null) return null;
        for (var iface : type.getInterfaces()) {
            if (iface == null) continue;
            var method = iface.getMethod(name, args);
            if (method != null && method.isDefault()) return method;
            var inherited = defaultMethod(iface, name, args);
            if (inherited != null) return inherited;
        }
        return defaultMethod(type.getSuperClass(), name, args);
    }
}
