package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.interpreter.Interpreter;
import java.util.function.Function;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.nativesupport.StandardLibrary;
import cn.langlang.javanter.runtime.nativesupport.StaticImportRegistry;
import cn.langlang.javanter.runtime.nativesupport.TypeRegistry;
import java.util.*;

/**
 * Resolution and execution of method invocation expressions (instance/static/script/
 * host/reflection/receiver-less calls).
 *
 * <p>Extracted from {@code ExpressionEvaluator} to keep expression evaluation from
 * also owning the full method-dispatch algorithm.</p>
 */
class InvocationEvaluator {
    private final Function<Expression, Object> expressionEvaluator;
    private final Interpreter interpreter;
    private final TypeRegistry typeRegistry;

    InvocationEvaluator(Function<Expression, Object> expressionEvaluator, Interpreter interpreter,
                        TypeRegistry typeRegistry) {
        this.expressionEvaluator = expressionEvaluator;
        this.interpreter = interpreter;
        this.typeRegistry = typeRegistry;
    }

    private Object resolveCallTarget(Expression targetExpr) {
        if (targetExpr instanceof IdentifierExpression) {
            String name = ((IdentifierExpression) targetExpr).getName();
            if (!interpreter.getCurrentEnv().hasVariable(name)
                    && !interpreter.getCurrentEnv().hasClass(name)) {
                Class<?> javaClass = typeRegistry.getClassLiteral(name);
                if (javaClass != null) {
                    return javaClass;
                }
            }
        }
        return expressionEvaluator.apply(targetExpr);
    }

    Object evaluate(MethodInvocationExpression node) {
        Object target = null;
        if (node.getTarget() != null) {
            target = resolveCallTarget(node.getTarget());
        }

        List<Object> args = new ArrayList<>();
        for (Expression arg : node.getArguments()) {
            args.add(expressionEvaluator.apply(arg));
        }

        // Resolution order for a receiver-less call (Java semantics):
        //   1. methods of the current class and its enclosing classes,
        //   2. explicitly imported/registered function values,
        //   3. static imports (Math.max, ...),
        //   4. the implicit `this` receiver.
        // Members of the class MUST win: previously the Math static-import fallback ran
        // first, so a user-defined static `max`/`abs` was silently replaced by Math's.
        if (target == null && node.getTarget() == null) {
            ScriptClass currentClass = interpreter.getCurrentEnv().getCurrentClass();
            while (currentClass != null && target == null) {
                ScriptMethod method = currentClass.getMethod(node.getMethodName(), args);
                if (method != null) {
                    if (method.isStatic()) {
                        target = currentClass;
                    } else {
                        RuntimeObject thisObj = interpreter.getCurrentEnv().getThisObject();
                        if (thisObj == null) {
                            throw new RuntimeException("Cannot call instance method '"
                                    + node.getMethodName() + "' from static context");
                        }
                        target = thisObj;
                    }
                }
                currentClass = currentClass.getEnclosingClass();
            }
        }

        if (target == null) {
            Object var = interpreter.getCurrentEnv().getVariable(node.getMethodName());
            if (var instanceof ScriptClass) {
                target = var;
            } else if (var instanceof StandardLibrary.StaticMethodHolder) {
                return ((StandardLibrary.StaticMethodHolder) var).invoke(args);
            } else if (var instanceof StaticImportRegistry.StaticMethodHolder) {
                return ((StaticImportRegistry.StaticMethodHolder) var).invoke(args);
            }
        }

        if (target == null && node.getTarget() == null) {
            Object staticImport = interpreter.getStdLib().resolveStaticImport(node.getMethodName());
            if (staticImport instanceof StaticImportRegistry.StaticMethodHolder) {
                return ((StaticImportRegistry.StaticMethodHolder) staticImport).invoke(args);
            } else if (staticImport instanceof StandardLibrary.StaticMethodHolder) {
                return ((StandardLibrary.StaticMethodHolder) staticImport).invoke(args);
            }
        }

        if (target == null && node.getTarget() == null) {
            RuntimeObject thisObj = interpreter.getCurrentEnv().getThisObject();
            if (thisObj != null) {
                target = thisObj;
            }
        }

        if (target == null && node.getTarget() instanceof IdentifierExpression) {
            String varName = ((IdentifierExpression) node.getTarget()).getName();
            target = interpreter.getCurrentEnv().getVariable(varName);

            if (target == null) {
                ScriptClass scriptClass = interpreter.getGlobalEnv().getClass(varName);
                if (scriptClass != null) {
                    target = scriptClass;
                }
            }

            if (target == null) {
                Class<?> javaClass = typeRegistry.getClassLiteral(varName);
                if (javaClass != null) {
                    target = javaClass;
                }
            }
        }

        // Explicit constructor invocations are consumed by the construction chain when
        // they are the first statement. Reaching one here means it appears later, which
        // Java rejects; silently ignoring it would skip the delegation.
        if (target instanceof SuperObject && "super".equals(node.getMethodName())) {
            throw new RuntimeException(
                    "Constructor invocation 'super(...)' must be the first statement of a constructor");
        }
        if (target instanceof RuntimeObject && "this".equals(node.getMethodName())) {
            throw new RuntimeException(
                    "Constructor invocation 'this(...)' must be the first statement of a constructor");
        }

        // ScriptMethod also implements Callable, but reflection calls on a method
        // handle (getName/invoke/parameter types...) must go to the reflection
        // dispatcher instead of being mistaken for a direct invocation.
        if (target instanceof Callable && !(target instanceof ScriptMethod)) {
            return ((Callable) target).call(interpreter, target, args);
        }

        if (target instanceof Class) {
            return interpreter.getStdLib().invokeMethod(target, node.getMethodName(), args);
        }

        if (target instanceof java.lang.reflect.Method) {
            return interpreter.getStdLib().invokeMethod(target, node.getMethodName(), args);
        }

        if (target instanceof java.lang.reflect.Field) {
            return interpreter.getStdLib().invokeMethod(target, node.getMethodName(), args);
        }

        if (target instanceof java.lang.reflect.Constructor) {
            return interpreter.getStdLib().invokeMethod(target, node.getMethodName(), args);
        }

        if (target instanceof ScriptClass) {
            ScriptClass scriptClass = (ScriptClass) target;
            interpreter.initializeClass(scriptClass);
            ScriptMethod method = scriptClass.getMethod(node.getMethodName(), args);
            if (method != null) {
                if (!method.isStatic()) {
                    throw new RuntimeException("Cannot call non-static method '" + node.getMethodName() +
                        "' from class '" + scriptClass.getName() + "'");
                }
                AccessController.checkMethodAccess(method, scriptClass, interpreter.getCurrentEnv());
                return interpreter.invokeMethod(null, method, args);
            }
        }

        if (target instanceof RuntimeObject) {
            RuntimeObject obj = (RuntimeObject) target;

            if (node.getMethodName().equals("getClass") && args.isEmpty()) {
                return obj.getScriptClass();
            }
            if (node.getMethodName().equals("getDeclaringClass") && args.isEmpty()) {
                ScriptClass scriptClass = obj.getScriptClass();
                if (scriptClass instanceof ScriptEnum) {
                    return scriptClass;
                }
                if (scriptClass != null && scriptClass.getSuperClass() instanceof ScriptEnum) {
                    return scriptClass.getSuperClass();
                }
            }

            ScriptMethod method = obj.getScriptClass().getMethod(node.getMethodName(), args);
            if (method == null) {
                // Inherited interface default methods are not found through the
                // superclass chain, so look them up in the interface hierarchy.
                method = findInterfaceDefaultMethod(obj.getScriptClass(), node.getMethodName(), args);
            }
            if (method != null) {
                AccessController.checkMethodAccess(method, obj.getScriptClass(), interpreter.getCurrentEnv());
                return interpreter.invokeMethod(obj, method, args);
            }
            if (obj.hasHostObject()) {
                // Script object extending a host class: forward unknown members to the
                // real host instance (e.g. t.start()/t.join() for an anonymous Thread).
                return interpreter.getStdLib().invokeMethod(obj.getHostObject(),
                        node.getMethodName(), args);
            }
        }

        if (target instanceof InterfaceSuperObject) {
            InterfaceSuperObject iso = (InterfaceSuperObject) target;
            ScriptMethod method = iso.getInterfaceClass().getMethod(node.getMethodName(), args);
            if (method != null && method.isDefault()) {
                return interpreter.invokeMethod(iso.getThisObject(), method, args);
            }
        }

        if (target instanceof SuperObject) {
            SuperObject superObj = (SuperObject) target;
            ScriptMethod method = superObj.getSuperClass().getMethod(node.getMethodName(), args);
            if (method != null) {
                return interpreter.invokeMethod(superObj.getTarget(), method, args);
            }
        }

        if (target instanceof StandardLibrary.StaticMethodHolder) {
            return interpreter.getStdLib().invokeMethod(target, node.getMethodName(), args);
        }

        return interpreter.getStdLib().invokeMethod(target, node.getMethodName(), args);
    }

    private ScriptMethod findInterfaceDefaultMethod(ScriptClass scriptClass, String name,
                                                    List<Object> args) {
        if (scriptClass == null) {
            return null;
        }
        for (ScriptClass iface : scriptClass.getInterfaces()) {
            if (iface == null) {
                continue;
            }
            ScriptMethod method = iface.getMethod(name, args);
            if (method != null && method.isDefault()) {
                return method;
            }
            ScriptMethod inherited = findInterfaceDefaultMethod(iface, name, args);
            if (inherited != null) {
                return inherited;
            }
        }
        return findInterfaceDefaultMethod(scriptClass.getSuperClass(), name, args);
    }
}
