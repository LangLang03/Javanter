package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.misc.EnumConstant;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;

/**
 * Enum declaration registration (constants, constructors, generated
 * {@code values()}/{@code valueOf()}/{@code name()}/{@code ordinal()}).
 *
 * <p>Extracted from {@code DeclarationExecutor} to keep declaration dispatch separate
 * from the per-declaration-kind work.</p>
 */
class EnumDeclarationHandler {
    private final Interpreter interpreter;

    EnumDeclarationHandler(Interpreter interpreter) {
        this.interpreter = interpreter;
    }

    Object handle(EnumDeclaration node) {
        String name = node.getName();
        String qualifiedName = interpreter.qualifyClassName(name);

        List<ScriptClass> interfaces = new ArrayList<>();
        for (Type iface : node.getInterfaces()) {
            interfaces.add(interpreter.resolveClass(iface));
        }

        ScriptEnum scriptEnum = new ScriptEnum(name, qualifiedName, node.getModifiers(),
                                                  interfaces, node);

        if (!interpreter.isNestedRegistration()) {
            interpreter.getGlobalEnv().defineClass(name, scriptEnum);
        }
        if (!qualifiedName.equals(name)) {
            interpreter.getGlobalEnv().defineClass(qualifiedName, scriptEnum);
        }
        interpreter.getLoadedClasses().put(
                interpreter.isNestedRegistration() ? qualifiedName : name, scriptEnum);

        for (FieldDeclaration field : node.getFields()) {
            ScriptField scriptField = new ScriptField(
                field.getName(), field.getModifiers(), field.getType(),
                field.getInitializer(), scriptEnum, field.getAnnotations());
            scriptEnum.addField(scriptField);
        }

        for (MethodDeclaration method : node.getMethods()) {
            ScriptMethod scriptMethod = new ScriptMethod(
                method.getName(), method.getModifiers(), method.getReturnType(),
                method.getParameters(), method.isVarArgs(), method.getBody(),
                scriptEnum, false, method.isDefault(), method.getAnnotations());
            scriptMethod.setExceptionTypes(method.getExceptionTypes());
            scriptEnum.addMethod(scriptMethod);
        }

        for (ConstructorDeclaration constructor : node.getConstructors()) {
            ScriptMethod scriptMethod = new ScriptMethod(
                constructor.getName(), constructor.getModifiers(), null,
                constructor.getParameters(), false, constructor.getBody(),
                scriptEnum, true, false, constructor.getAnnotations());
            scriptMethod.setExceptionTypes(constructor.getExceptionTypes());
            scriptEnum.addConstructor(scriptMethod);
        }

        for (InitializerBlock init : node.getInitializers()) {
            if (init.isStatic()) {
                scriptEnum.addStaticInitializer(init);
            } else {
                scriptEnum.addInstanceInitializer(init);
            }
        }
        
        int ordinal = 0;
        for (EnumConstant constant : node.getConstants()) {
            ScriptClass constantClass = scriptEnum;

            if (constant.getAnonymousClass() != null) {
                ClassDeclaration anonClass = constant.getAnonymousClass();
                constantClass = new ScriptClass(name + "$" + constant.getName(), name + "$" + constant.getName(),
                    0, scriptEnum, new ArrayList<>(), anonClass);

                for (FieldDeclaration field : anonClass.getFields()) {
                    ScriptField scriptField = new ScriptField(
                        field.getName(), field.getModifiers(), field.getType(),
                        field.getInitializer(), constantClass, field.getAnnotations());
                    constantClass.addField(scriptField);
                }

                for (MethodDeclaration method : anonClass.getMethods()) {
                    ScriptMethod scriptMethod = new ScriptMethod(
                        method.getName(), method.getModifiers(), method.getReturnType(),
                        method.getParameters(), method.isVarArgs(), method.getBody(),
                        constantClass, false, method.isDefault(), method.getAnnotations());
                    constantClass.addMethod(scriptMethod);
                }
            }

            RuntimeObject enumObj = new RuntimeObject(constantClass);
            enumObj.setField(ScriptEnum.NAME_FIELD, constant.getName());
            enumObj.setField(ScriptEnum.ORDINAL_FIELD, ordinal);

            for (ScriptField field : scriptEnum.getFields().values()) {
                if (!field.isStatic()) {
                    Object value = null;
                    if (field.getInitializer() != null) {
                        value = field.getInitializer().accept(interpreter.getExpressionEvaluator());
                    }
                    enumObj.setField(field.getName(), value);
                }
            }

            if (!constant.getArguments().isEmpty()) {
                List<Object> args = new ArrayList<>();
                for (cn.langlang.javanter.ast.expression.Expression arg : constant.getArguments()) {
                    args.add(arg.accept(interpreter.getExpressionEvaluator()));
                }
                ScriptMethod constructor = interpreter.findConstructor(scriptEnum, args);
                if (constructor != null) {
                    interpreter.invokeMethod(enumObj, constructor, args);
                }
            } else if (!scriptEnum.getConstructors().isEmpty()) {
                ScriptMethod defaultConstructor = interpreter.findConstructor(scriptEnum, new ArrayList<>());
                if (defaultConstructor != null) {
                    interpreter.invokeMethod(enumObj, defaultConstructor, new ArrayList<>());
                }
            }

            scriptEnum.addConstant(constant.getName(), enumObj, ordinal);
            interpreter.getGlobalEnv().defineVariable(constant.getName(), enumObj);
            ordinal++;
        }

        generateEnumMethods(scriptEnum);

        return null;
    }

    private void generateEnumMethods(ScriptEnum scriptEnum) {
        ScriptMethod valuesMethod = new ScriptMethod(
            "values",
            Modifier.PUBLIC | Modifier.STATIC,
            new cn.langlang.javanter.ast.type.Type(null, scriptEnum.getName() + "[]", null, 0, null),
            new ArrayList<>(),
            false,
            null,
            scriptEnum,
            false,
            false,
            new ArrayList<>()
        );
        valuesMethod.setNativeImplementation((target, args) -> scriptEnum.values());
        scriptEnum.addMethod(valuesMethod);

        List<ParameterDeclaration> valueOfParams = new ArrayList<>();
        valueOfParams.add(new ParameterDeclaration(
            null, 0, new cn.langlang.javanter.ast.type.Type(null, "String", null, 0, null), "name", false, new ArrayList<>()
        ));

        ScriptMethod valueOfMethod = new ScriptMethod(
            "valueOf",
            Modifier.PUBLIC | Modifier.STATIC,
            new cn.langlang.javanter.ast.type.Type(null, scriptEnum.getName(), null, 0, null),
            valueOfParams,
            false,
            null,
            scriptEnum,
            false,
            false,
            new ArrayList<>()
        );
        valueOfMethod.setNativeImplementation((target, args) -> {
            String enumName = (String) args[0];
            return scriptEnum.valueOf(enumName);
        });
        scriptEnum.addMethod(valueOfMethod);

        // Every enum constant inherits Enum.name() and Enum.ordinal().
        ScriptMethod nameMethod = new ScriptMethod(
            "name", Modifier.PUBLIC,
            new cn.langlang.javanter.ast.type.Type(null, "String", null, 0, null),
            new ArrayList<>(), false, null, scriptEnum, false, false, new ArrayList<>());
        nameMethod.setNativeImplementation((receiver, args) -> {
            if (receiver instanceof RuntimeObject) {
                Object name = ((RuntimeObject) receiver).getField(ScriptEnum.NAME_FIELD);
                return name != null ? name.toString() : null;
            }
            return null;
        });
        scriptEnum.addMethod(nameMethod);

        ScriptMethod ordinalMethod = new ScriptMethod(
            "ordinal", Modifier.PUBLIC,
            new cn.langlang.javanter.ast.type.Type(null, "int", null, 0, null),
            new ArrayList<>(), false, null, scriptEnum, false, false, new ArrayList<>());
        ordinalMethod.setNativeImplementation((receiver, args) -> {
            if (receiver instanceof RuntimeObject) {
                return ((RuntimeObject) receiver).getField(ScriptEnum.ORDINAL_FIELD);
            }
            return 0;
        });
        scriptEnum.addMethod(ordinalMethod);
    }

}
