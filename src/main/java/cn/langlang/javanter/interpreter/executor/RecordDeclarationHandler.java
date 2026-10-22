package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;

/**
 * Record declaration registration (components, accessors, canonical constructor and
 * generated value-semantics methods).
 *
 * <p>Extracted from {@code DeclarationExecutor}.</p>
 */
class RecordDeclarationHandler {
    private final Interpreter interpreter;

    RecordDeclarationHandler(Interpreter interpreter) {
        this.interpreter = interpreter;
    }

    Object handle(RecordDeclaration node) {
        String name = node.getName();
        String qualifiedName = interpreter.qualifyClassName(name);

        List<ScriptClass> interfaces = new ArrayList<>();
        for (Type iface : node.getImplementsInterfaces()) {
            interfaces.add(interpreter.resolveClass(iface));
        }

        ScriptClass recordClass = new ScriptClass(name, qualifiedName, Modifier.FINAL | Modifier.RECORD | node.getModifiers(),
                                                  null, interfaces, node);

        if (!interpreter.isNestedRegistration()) {
            interpreter.getGlobalEnv().defineClass(name, recordClass);
        }
        if (!qualifiedName.equals(name)) {
            interpreter.getGlobalEnv().defineClass(qualifiedName, recordClass);
        }
        interpreter.getLoadedClasses().put(
                interpreter.isNestedRegistration() ? qualifiedName : name, recordClass);

        for (RecordDeclaration.RecordComponent component : node.getComponents()) {
            ScriptField scriptField = new ScriptField(
                component.getName(), Modifier.PRIVATE | Modifier.FINAL, component.getType(),
                null, recordClass, component.getAnnotations());
            recordClass.addField(scriptField);

            // A user-declared accessor takes precedence over the generated one.
            if (hasUserAccessor(node, component)) {
                continue;
            }

            Type returnType = component.getType();
            List<ParameterDeclaration> accessorParams = new ArrayList<>();
            ScriptMethod accessor = new ScriptMethod(
                component.getName(), Modifier.PUBLIC, returnType,
                accessorParams, false, null, recordClass, false, false,
                component.getAnnotations()
            );
            final String fieldName = component.getName();
            accessor.setNativeImplementation((target, args) -> {
                if (target instanceof RuntimeObject) {
                    RuntimeObject robj = (RuntimeObject) target;
                    return robj.getField(fieldName);
                }
                return null;
            });
            recordClass.addMethod(accessor);
        }

        for (MethodDeclaration method : node.getMethods()) {
            ScriptMethod scriptMethod = new ScriptMethod(
                method.getName(), method.getModifiers(), method.getReturnType(),
                method.getParameters(), method.isVarArgs(), method.getBody(),
                recordClass, false, method.isDefault(), method.getAnnotations());
            scriptMethod.setExceptionTypes(method.getExceptionTypes());
            recordClass.addMethod(scriptMethod);
        }

        for (FieldDeclaration field : node.getStaticFields()) {
            ScriptField scriptField = new ScriptField(
                field.getName(), field.getModifiers(), field.getType(),
                field.getInitializer(), recordClass, field.getAnnotations());
            recordClass.addField(scriptField);
        }

        // Explicit canonical / compact constructors from the record body.
        for (ConstructorDeclaration constructor : node.getConstructors()) {
            ScriptMethod scriptMethod = new ScriptMethod(
                constructor.getName(), constructor.getModifiers(), null,
                constructor.getParameters(), isVarArgsConstructor(constructor),
                constructor.getBody(), recordClass, true, false,
                constructor.getAnnotations());
            scriptMethod.setExceptionTypes(constructor.getExceptionTypes());
            recordClass.addConstructor(scriptMethod);
        }

        for (InitializerBlock init : node.getInitializers()) {
            if (init.isStatic()) {
                recordClass.addStaticInitializer(init);
            } else {
                recordClass.addInstanceInitializer(init);
            }
        }

        generateRecordMethods(recordClass, node);

        return null;
    }

    private void generateRecordMethods(ScriptClass recordClass, RecordDeclaration node) {
        Type stringType = new Type(null, "String", null, 0, null);
        List<ParameterDeclaration> toStringParams = new ArrayList<>();
        ScriptMethod toStringMethod = new ScriptMethod(
            "toString", Modifier.PUBLIC, stringType,
            toStringParams, false, null, recordClass, false, false, new ArrayList<>()
        );
        toStringMethod.setNativeImplementation((target, args) -> {
            Object self = target;
            StringBuilder sb = new StringBuilder();
            sb.append(recordClass.getName()).append("[");
            boolean first = true;
            for (RecordDeclaration.RecordComponent comp : node.getComponents()) {
                if (!first) sb.append(", ");
                Object value = self instanceof RuntimeObject
                        ? ((RuntimeObject) self).getField(comp.getName()) : null;
                sb.append(comp.getName()).append("=").append(value);
                first = false;
            }
            sb.append("]");
            return sb.toString();
        });
        recordClass.addMethod(toStringMethod);

        Type intType = new Type(null, "int", null, 0, null);
        List<ParameterDeclaration> hashCodeParams = new ArrayList<>();
        ScriptMethod hashCodeMethod = new ScriptMethod(
            "hashCode", Modifier.PUBLIC, intType,
            hashCodeParams, false, null, recordClass, false, false, new ArrayList<>()
        );
        hashCodeMethod.setNativeImplementation((target, args) -> {
            Object self = target;
            int result = 1;
            for (RecordDeclaration.RecordComponent comp : node.getComponents()) {
                Object value = self instanceof RuntimeObject
                        ? ((RuntimeObject) self).getField(comp.getName()) : null;
                result = 31 * result
                        + cn.langlang.javanter.runtime.DeepValues.hashCode(value);
            }
            return result;
        });
        recordClass.addMethod(hashCodeMethod);

        Type objectType = new Type(null, "Object", null, 0, null);
        List<ParameterDeclaration> equalsParams = new ArrayList<>();
        equalsParams.add(new ParameterDeclaration(null, 0, objectType, "obj", false, new ArrayList<>()));
        ScriptMethod equalsMethod = new ScriptMethod(
            "equals", Modifier.PUBLIC, new Type(null, "boolean", null, 0, null),
            equalsParams, false, null, recordClass, false, false, new ArrayList<>()
        );
        equalsMethod.setNativeImplementation((target, args) -> {
            Object self = target;
            Object other = args[0];
            if (!(self instanceof RuntimeObject) || !(other instanceof RuntimeObject)) {
                return false;
            }
            RuntimeObject selfObject = (RuntimeObject) self;
            RuntimeObject otherObject = (RuntimeObject) other;
            // Compare logical class identity (records of the same declaration) and
            // every component value - a record's equals is value based.
            if (!java.util.Objects.equals(selfObject.getScriptClass(),
                    otherObject.getScriptClass())) {
                return false;
            }
            for (RecordDeclaration.RecordComponent comp : node.getComponents()) {
                if (!cn.langlang.javanter.runtime.DeepValues.equals(
                        selfObject.getField(comp.getName()),
                        otherObject.getField(comp.getName()))) {
                    return false;
                }
            }
            return true;
        });
        recordClass.addMethod(equalsMethod);

        if (!node.getConstructors().isEmpty()) {
            // Explicit canonical or compact constructor supplied by the record body.
            return;
        }
        List<ParameterDeclaration> constructorParams = new ArrayList<>();
        for (int i = 0; i < node.getComponents().size(); i++) {
            RecordDeclaration.RecordComponent comp = node.getComponents().get(i);
            boolean last = i == node.getComponents().size() - 1;
            constructorParams.add(new ParameterDeclaration(null, 0, comp.getType(), comp.getName(),
                    last && comp.isVarArgs(), comp.getAnnotations()));
        }
        boolean varArgsConstructor = !node.getComponents().isEmpty()
                && node.getComponents().get(node.getComponents().size() - 1).isVarArgs();
        ScriptMethod canonicalConstructor = new ScriptMethod(
            node.getName(), Modifier.PUBLIC, null,
            constructorParams, varArgsConstructor, null, recordClass, true, false,
            new ArrayList<>()
        );
        final List<RecordDeclaration.RecordComponent> components = node.getComponents();
        canonicalConstructor.setNativeImplementation((target, args) -> {
            if (target instanceof RuntimeObject) {
                RuntimeObject robj = (RuntimeObject) target;
                int fixedCount = components.size();
                if (varArgsConstructor) {
                    fixedCount = components.size() - 1;
                }
                for (int i = 0; i < fixedCount; i++) {
                    robj.setField(components.get(i).getName(), args[i]);
                }
                if (varArgsConstructor) {
                    RecordDeclaration.RecordComponent last = components.get(components.size() - 1);
                    robj.setField(last.getName(), packVarArgs(last.getType(), args, fixedCount));
                }
            }
            return target;
        });
        recordClass.addConstructor(canonicalConstructor);
    }


    /** Packs trailing constructor arguments into the varargs component array. */
    private Object packVarArgs(Type varArgsType, Object[] args, int from) {
        int count = Math.max(0, args.length - from);
        int dimensions = varArgsType != null ? varArgsType.getArrayDimensions() : 0;
        String elementName = varArgsType != null ? varArgsType.getName() : "Object";
        if (dimensions > 1) {
            Object[] nested = new Object[count];
            for (int i = 0; i < count; i++) {
                nested[i] = args[from + i];
            }
            return nested;
        }
        Class<?> elementClass = cn.langlang.javanter.runtime.TypeConstants
                .getPrimitiveClass(elementName);
        if (elementClass == null) {
            elementClass = Object.class;
        }
        Object array = java.lang.reflect.Array.newInstance(elementClass, count);
        for (int i = 0; i < count; i++) {
            java.lang.reflect.Array.set(array, i, args[from + i]);
        }
        return array;
    }

    private boolean hasUserAccessor(RecordDeclaration node, RecordDeclaration.RecordComponent component) {
        for (MethodDeclaration method : node.getMethods()) {
            if (method.getName().equals(component.getName())
                    && method.getParameters().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private boolean isVarArgsConstructor(ConstructorDeclaration constructor) {
        return !constructor.getParameters().isEmpty()
                && constructor.getParameters().get(constructor.getParameters().size() - 1).isVarArgs();
    }
}
