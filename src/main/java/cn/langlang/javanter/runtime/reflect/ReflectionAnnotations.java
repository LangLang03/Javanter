package cn.langlang.javanter.runtime.reflect;

import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.ScriptClass;
import java.lang.reflect.Array;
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
        String typeName = annotation.getTypeName();
        String simpleName = typeName.contains(".")
                ? typeName.substring(typeName.lastIndexOf('.') + 1) : typeName;

        ScriptClass scriptAnnotationType = findScriptClass(simpleName, engine);
        Map<String, Object> evaluated = evaluateValues(annotation, declaringClass, engine);
        if (scriptAnnotationType != null) {
            return new ScriptAnnotationValue(typeName, scriptAnnotationType, evaluated);
        }

        Class<?> annotationClass = resolveHostAnnotationClass(typeName);
        if (annotationClass == null || !annotationClass.isAnnotation()) {
            return new ScriptAnnotationValue(typeName, null, evaluated);
        }
        return createProxy(annotationClass, evaluated);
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

    private static ScriptClass findScriptClass(String simpleName, ExecutionEngine engine) {
        if (engine == null) {
            return null;
        }
        ScriptClass scriptClass = engine.getGlobalEnv().getClass(simpleName);
        if (scriptClass == null) {
            scriptClass = engine.getGlobalEnv().getClass("java.lang." + simpleName);
        }
        return scriptClass;
    }

    private static Class<?> resolveHostAnnotationClass(String typeName) {
        try {
            return Class.forName(typeName);
        } catch (ClassNotFoundException ignored) {
            // fall through to java.lang
        }
        if (!typeName.contains(".")) {
            try {
                return Class.forName("java.lang." + typeName);
            } catch (ClassNotFoundException ignored) {
                // unknown annotation type
            }
        }
        return null;
    }

    private static Map<String, Object> evaluateValues(Annotation annotation,
                                                      ScriptClass declaringClass,
                                                      ExecutionEngine engine) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<String, Expression> entry : annotation.getElementValues().entrySet()) {
            try {
                values.put(entry.getKey(), engine.evaluateExpression(entry.getValue()));
            } catch (RuntimeException e) {
                values.put(entry.getKey(), null);
            }
        }
        return values;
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
