package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.declaration.RecordDeclaration;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.reflect.ReflectionAnnotations;
import cn.langlang.javanter.runtime.reflect.ReflectionTypes;
import cn.langlang.javanter.runtime.reflect.ScriptAnnotationValue;
import cn.langlang.javanter.runtime.reflect.ScriptRecordComponentValue;
import java.lang.reflect.Type;
import java.util.*;

/**
 * Annotation / record-component / type-variable metadata helpers for script
 * reflection. Extracted from {@code ScriptReflectionDispatcher} to keep that class
 * focused on member dispatch.
 */
class ScriptReflectionMetadata {
    private static final List<Object> NO_ANNOTATIONS = Collections.emptyList();
    private final ExecutionEngine interpreter;

    ScriptReflectionMetadata(ExecutionEngine interpreter) {
        this.interpreter = interpreter;
    }

    List<Type> typeVariables(List<TypeParameter> parameters, ScriptClass declaringClass,
                                     ScriptMethod declaringMethod) {
        List<Type> values = new ArrayList<>();
        if (parameters == null) {
            return values;
        }
        for (TypeParameter parameter : parameters) {
            List<Type> bounds = new ArrayList<>();
            for (cn.langlang.javanter.ast.type.Type bound : parameter.getBounds()) {
                bounds.add(ReflectionTypes.valueOf(bound, declaringClass, declaringMethod));
            }
            values.add(new ReflectionTypes.TypeVariableValue(parameter.getName(), bounds));
        }
        return values;
    }

    List<ScriptRecordComponentValue> recordComponents(ScriptClass scriptClass) {
        if (!scriptClass.isRecord() || !(scriptClass.getAstNode() instanceof RecordDeclaration)) {
            return null;
        }
        RecordDeclaration record = (RecordDeclaration) scriptClass.getAstNode();
        List<ScriptRecordComponentValue> components = new ArrayList<>();
        for (RecordDeclaration.RecordComponent component : record.getComponents()) {
            ScriptMethod accessor = scriptClass.getMethod(component.getName(),
                    Collections.emptyList());
            Object typeValue = resolveTypeValue(component.getType());
            Type genericType = ReflectionTypes.valueOf(component.getType(), scriptClass, null);
            components.add(new ScriptRecordComponentValue(component.getName(), typeValue,
                    genericType, accessor, scriptClass,
                    annotationsOf(scriptClass, component.getAnnotations())));
        }
        return components;
    }

    List<Object> annotationsOf(ScriptClass declaringClass) {
        if (declaringClass.getAstNode() == null) {
            return NO_ANNOTATIONS;
        }
        return annotationsOf(declaringClass, declaringClass.getAstNode().getAnnotations());
    }

    List<Object> annotationsOf(ScriptClass declaringClass, List<Annotation> annotations) {
        if (annotations == null || annotations.isEmpty()) {
            return NO_ANNOTATIONS;
        }
        return ReflectionAnnotations.values(annotations, declaringClass, interpreter);
    }

    Object findClassAnnotationValue(ScriptClass declaringClass, Object typeArgument) {
        if (typeArgument == null) {
            return null;
        }
        if (typeArgument instanceof ScriptAnnotationValue) {
            return typeArgument;
        }
        List<Annotation> annotations = declaringClass.getAstNode() != null
                ? declaringClass.getAstNode().getAnnotations() : Collections.emptyList();
        Annotation annotation = ReflectionAnnotations.findAnnotation(annotations, typeArgument);
        return annotation == null ? null
                : ReflectionAnnotations.toValue(annotation, declaringClass, interpreter);
    }

    List<Object> annotationsOf(ScriptMethod method) {
        if (method.getAnnotations().isEmpty()) {
            return NO_ANNOTATIONS;
        }
        return ReflectionAnnotations.values(method.getAnnotations(),
                method.getDeclaringClass(), interpreter);
    }

    Object findMethodAnnotationValue(ScriptMethod method, Object typeArgument) {
        Annotation annotation = ReflectionAnnotations.findAnnotation(
                method.getAnnotations(), typeArgument);
        return annotation == null ? null
                : ReflectionAnnotations.toValue(annotation, method.getDeclaringClass(), interpreter);
    }

    List<Object> annotationsOf(ScriptField field) {
        if (field.getAnnotations().isEmpty()) {
            return NO_ANNOTATIONS;
        }
        return ReflectionAnnotations.values(field.getAnnotations(),
                field.getDeclaringClass(), interpreter);
    }

    Object findFieldAnnotationValue(ScriptField field, Object typeArgument) {
        Annotation annotation = ReflectionAnnotations.findAnnotation(
                field.getAnnotations(), typeArgument);
        return annotation == null ? null
                : ReflectionAnnotations.toValue(annotation, field.getDeclaringClass(), interpreter);
    }

    private Object resolveTypeValue(cn.langlang.javanter.ast.type.Type type) {
        if (type == null) {
            return null;
        }
        String name = type.getName();
        int dimensions = type.getArrayDimensions();
        Class<?> primitive = cn.langlang.javanter.runtime.TypeConstants.getPrimitiveClass(name);
        if (primitive != null) {
            return dimensions == 0 ? primitive
                    : java.lang.reflect.Array.newInstance(primitive, new int[dimensions]).getClass();
        }
        ScriptClass scriptClass = interpreter.getGlobalEnv().getClass(name);
        if (scriptClass != null) {
            return scriptClass;
        }
        Class<?> hostClass = cn.langlang.javanter.runtime.model.TypeMatcher.resolveHostClass(name);
        if (hostClass == null) {
            hostClass = Object.class;
        }
        if (dimensions == 0) {
            return hostClass;
        }
        return java.lang.reflect.Array.newInstance(hostClass, new int[dimensions]).getClass();
    }
}
