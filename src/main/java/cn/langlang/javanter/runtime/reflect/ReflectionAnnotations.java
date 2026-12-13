package cn.langlang.javanter.runtime.reflect;

import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.runtime.ClassLoading;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.ScriptClass;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts script AST annotations to reflection values.
 *
 * <p>Host annotation types are exposed as dynamic proxies implementing the real
 * annotation interface, so script code can call element methods and
 * {@code annotationType()}. Script-declared (or otherwise unresolvable) annotation
 * types yield {@link ScriptAnnotationValue} view objects.</p>
 */
public final class ReflectionAnnotations {
    private ReflectionAnnotations() {}

    public static List<Object> values(List<Annotation> annotations, ScriptClass declaringClass,
                                      ExecutionEngine engine) {
        List<Object> values = new ArrayList<>();
        if (annotations == null) {
            return values;
        }
        for (Annotation annotation : annotations) {
            Object value = toValue(annotation, declaringClass, engine);
            if (value != null) {
                values.add(value);
            }
        }
        return values;
    }

    public static Object toValue(Annotation annotation, ScriptClass declaringClass,
                                 ExecutionEngine engine) {
        if (annotation == null) {
            return null;
        }
        if (declaringClass == null || declaringClass.getEnvironment() == null) return evaluate(annotation, engine);
        var scope = declaringClass.getEnvironment().push();
        scope.setCurrentClass(declaringClass);
        return engine.inScope(scope, () -> evaluate(annotation, engine));
    }

    private static Object evaluate(Annotation annotation, ExecutionEngine engine) {
        String typeName = annotation.getTypeName();
        var scope = engine.getCurrentEnv();
        var values = new LinkedHashMap<String, Object>();
        annotation.getElementValues().forEach((key, expr) -> values.put(key, engine.evaluateExpression(expr)));
        var script = scope.getClass(typeName);
        if (script != null) return new ScriptAnnotationValue(typeName, script, values);
        var host = ClassLoading.resolveHostClass(typeName, scope);
        if (host != null && host.isAnnotation()) return createProxy(host, values);
        return new ScriptAnnotationValue(typeName, null, values);
    }

    /** Finds the AST annotation matching a host Class/ScriptClass/String type argument. */
    public static Annotation findAnnotation(List<Annotation> annotations, Object type) {
        if (annotations == null || type == null) {
            return null;
        }
        String wanted;
        String wantedQualified;
        if (type instanceof Class) {
            wanted = ((Class<?>) type).getSimpleName();
            wantedQualified = ((Class<?>) type).getName();
        } else if (type instanceof ScriptClass) {
            wanted = ((ScriptClass) type).getName();
            wantedQualified = ((ScriptClass) type).getQualifiedName();
        } else {
            wanted = String.valueOf(type);
            wantedQualified = wanted;
        }
        for (Annotation annotation : annotations) {
            String name = annotation.getTypeName();
            String simple = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : name;
            if (name.equals(wantedQualified) || simple.equals(wanted)
                    || name.equals(wanted)) {
                return annotation;
            }
        }
        return null;
    }

    private static Object createProxy(Class<?> annotationClass, Map<String, Object> values) {
        ClassLoader classLoader = annotationClass.getClassLoader();
        return Proxy.newProxyInstance(
                classLoader != null ? classLoader : ReflectionAnnotations.class.getClassLoader(),
                new Class<?>[]{annotationClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("annotationType".equals(name) && (args == null || args.length == 0)) {
                        return annotationClass;
                    }
                    if ("toString".equals(name) && (args == null || args.length == 0)) {
                        return "@" + annotationClass.getName() + values;
                    }
                    if ("hashCode".equals(name) && (args == null || args.length == 0)) {
                        return values.hashCode();
                    }
                    if ("equals".equals(name) && args != null && args.length == 1) {
                        return proxy == args[0];
                    }
                    Object raw = values.containsKey(name) ? values.get(name) : method.getDefaultValue();
                    return coerce(raw, method.getReturnType());
                });
    }

    private static Object coerce(Object value, Class<?> targetType) {
        if (value == null) {
            return targetType.isPrimitive()
                    ? cn.langlang.javanter.runtime.TypeConstants.getDefaultValue(targetType.getName())
                    : null;
        }
        if (targetType.isInstance(value)) {
            return value;
        }
        if (targetType.isArray()) {
            Object arrayValue = value;
            if (!value.getClass().isArray() && !(value instanceof List)) {
                // Java annotation array elements accept a single value without braces.
                List<Object> single = new ArrayList<>();
                single.add(value);
                arrayValue = single;
            }
            return TypeConverter.convertToArray(arrayValue, targetType);
        }
        if (targetType == Class.class) {
            return value instanceof Class ? value : null;
        }
        if (targetType.isEnum()) {
            return null;
        }
        return TypeConverter.convertToType(value, targetType);
    }
}
