package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.nativesupport.NativeMethod;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Programmatic construction/mutation API for {@link ScriptClass}: creating nested
 * classes and registering native methods, constructors and fields from Java code.
 *
 * <p>Kept separate from the model class instead of exposing builder methods on it.</p>
 */
public final class ScriptClassBuilder {
    private ScriptClassBuilder() {}

    // ---------------------------------------------------------------- nested types

    public static ScriptClass createInnerClass(ScriptClass self, String name, int modifiers) {
        return createInnerClass(self, name, modifiers, null, new ArrayList<>());
    }

    public static ScriptClass createInnerClass(ScriptClass self, String name, int modifiers,
                                               ScriptClass superClass) {
        return createInnerClass(self, name, modifiers, superClass, new ArrayList<>());
    }

    public static ScriptClass createInnerClass(ScriptClass self, String name, int modifiers,
                                               ScriptClass superClass,
                                               List<ScriptClass> interfaces) {
        String qualifiedName = self.getQualifiedName() + "$" + name;
        ScriptClass innerClass = new ScriptClass(name, qualifiedName, modifiers,
                superClass, interfaces, null);
        innerClass.setEnclosingClass(self);
        self.addNestedType(innerClass);
        return innerClass;
    }

    public static ScriptClass registerInnerClass(ScriptClass self, String name, int modifiers) {
        return registerInnerClass(self, createInnerClass(self, name, modifiers));
    }

    public static ScriptClass registerInnerClass(ScriptClass self, String name, int modifiers,
                                                 ScriptClass superClass) {
        return registerInnerClass(self, createInnerClass(self, name, modifiers, superClass));
    }

    public static ScriptClass registerInnerClass(ScriptClass self, String name, int modifiers,
                                                 ScriptClass superClass,
                                                 List<ScriptClass> interfaces) {
        return registerInnerClass(self, createInnerClass(self, name, modifiers, superClass, interfaces));
    }

    private static ScriptClass registerInnerClass(ScriptClass self, ScriptClass innerClass) {
        Environment environment = self.getEnvironment();
        if (environment == null) {
            throw new IllegalStateException(
                    "Environment not set. Use registerClass() to create classes with environment.");
        }
        innerClass.setEnvironment(environment);
        environment.defineClass(innerClass.getName(), innerClass);
        environment.defineClass(innerClass.getQualifiedName(), innerClass);
        return innerClass;
    }

    // ---------------------------------------------------------------- methods

    public static ScriptClass registerMethod(ScriptClass self, String methodName,
                                             BiFunction<Object, Object[], Object> implementation) {
        return registerMethod(self, methodName, Modifier.PUBLIC, implementation);
    }

    public static ScriptClass registerMethod(ScriptClass self, String methodName, int modifiers,
                                             BiFunction<Object, Object[], Object> implementation) {
        NativeMethod method = NativeMethod.createVarArgs(methodName, modifiers, "Object", self,
                implementation);
        self.addMethod(method);
        return self;
    }

    public static ScriptClass registerMethod(ScriptClass self, String methodName, int modifiers,
                                             String returnType, String[] paramTypes,
                                             String[] paramNames,
                                             BiFunction<Object, Object[], Object> implementation) {
        NativeMethod method = NativeMethod.create(methodName, modifiers, returnType, paramTypes,
                paramNames, self, implementation);
        self.addMethod(method);
        return self;
    }

    public static ScriptClass registerStaticMethod(ScriptClass self, String methodName,
                                                   BiFunction<Object, Object[], Object> implementation) {
        return registerMethod(self, methodName, Modifier.PUBLIC | Modifier.STATIC, implementation);
    }

    public static ScriptClass registerStaticMethod(ScriptClass self, String methodName,
                                                   int modifiers,
                                                   BiFunction<Object, Object[], Object> implementation) {
        return registerMethod(self, methodName, modifiers | Modifier.STATIC, implementation);
    }

    // ---------------------------------------------------------------- constructors

    public static ScriptClass registerConstructor(ScriptClass self,
                                                  BiFunction<Object, Object[], Object> implementation) {
        return registerConstructor(self, Modifier.PUBLIC, implementation);
    }

    public static ScriptClass registerConstructor(ScriptClass self, int modifiers,
                                                  BiFunction<Object, Object[], Object> implementation) {
        NativeMethod constructor = new NativeMethod(self.getName(), modifiers,
                new Type(null, self.getName(), new ArrayList<>(), 0, new ArrayList<>()),
                new ArrayList<>(), false, self, true, implementation);
        self.addConstructor(constructor);
        return self;
    }

    // ---------------------------------------------------------------- fields

    public static ScriptClass registerField(ScriptClass self, String fieldName, Object value) {
        return registerField(self, fieldName, Modifier.PUBLIC, value);
    }

    public static ScriptClass registerField(ScriptClass self, String fieldName, int modifiers,
                                            Object value) {
        Type fieldType = new Type(null,
                value != null ? value.getClass().getSimpleName() : "Object",
                new ArrayList<>(), 0, new ArrayList<>());
        ScriptField field = new ScriptField(fieldName, modifiers, fieldType, null, self);
        self.addField(field);
        if ((modifiers & Modifier.STATIC) != 0) {
            self.putStaticFieldValue(fieldName, value);
        }
        return self;
    }

    public static ScriptClass registerStaticField(ScriptClass self, String fieldName,
                                                  Object value) {
        return registerField(self, fieldName, Modifier.PUBLIC | Modifier.STATIC, value);
    }

    public static ScriptClass registerStaticField(ScriptClass self, String fieldName, int modifiers,
                                                  Object value) {
        return registerField(self, fieldName, modifiers | Modifier.STATIC, value);
    }

    // ---------------------------------------------------------------- invocation

    /** Invokes a static method using the current execution context. */
    public static Object invokeStaticMethod(ScriptClass self, String methodName,
                                            List<Object> args) {
        cn.langlang.javanter.runtime.ExecutionContext context =
                RuntimeObject.getCurrentContext();
        if (context == null) {
            throw new RuntimeException("No execution context available for static method invocation");
        }
        List<Object> effectiveArgs = args != null ? args : java.util.Collections.emptyList();
        ScriptMethod method = self.getMethod(methodName, effectiveArgs);
        if (method == null) {
            throw new RuntimeException("Static method " + methodName + " not found in class "
                    + self.getName());
        }
        if (!method.isStatic()) {
            throw new RuntimeException("Method " + methodName + " is not static");
        }
        return context.invokeMethod(null, method, effectiveArgs);
    }

    public static Object invokeStaticMethod(ScriptClass self, String methodName, Object... args) {
        return invokeStaticMethod(self, methodName,
                args != null ? java.util.Arrays.asList(args) : java.util.Collections.emptyList());
    }

}
