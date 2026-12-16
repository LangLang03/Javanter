package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.runtime.exception.ControlFlow;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Both class and instance initializers execute linked fields and blocks in source order. */
record ClassInitializer(Interpreter engine) {
    private record Step(ASTNode node, ScriptField field) {}
    private static final Comparator<Step> SOURCE_ORDER = Comparator
            .comparingInt((Step step) -> step.node().getToken() == null ? 0 : step.node().getLine())
            .thenComparingInt(step -> step.node().getToken() == null ? 0 : step.node().getColumn());

    void initializeClass(ScriptClass type) {
        if (type == null || type.isInitialized()) return;
        type.initializeOnce(() -> {
            // A parent initializer may recursively observe the subclass before its body runs.
            for (var field : type.getFields().values()) {
                if (field.isStatic() && !type.getStaticFieldValues().containsKey(field.getName())) {
                    type.putStaticFieldValue(field.getName(), field.defaultValue());
                }
            }
            initializeClass(type.getSuperClass());
            run(type, null);
        });
    }

    void initializeInstanceMembersIncludingSupers(ScriptClass type, RuntimeObject instance) {
        if (type.getSuperClass() != null) initializeInstanceMembersIncludingSupers(type.getSuperClass(), instance);
        initializeInstanceMembers(type, instance);
    }

    void initializeInstanceMembers(ScriptClass type, RuntimeObject instance) {
        run(type, instance);
    }

    private void run(ScriptClass type, RuntimeObject instance) {
        var steps = ordered(type, instance == null);
        if (steps.isEmpty()) return;
        var scope = engine.scopeOf(type).push();
        scope.setCurrentClass(type);
        scope.setThisObject(instance);
        if (instance != null) instance.getCapturedVariables().forEach(scope::defineVariable);
        engine.inScope(scope, () -> {
            try {
                for (var step : steps) {
                    if (step.node() instanceof InitializerBlock block) {
                        engine.executeInitializer(block);
                    } else {
                        var field = step.field();
                        Object value = ValueConversions.initialValue(field.getType(), engine.evaluateExpression(field.getInitializer()));
                        if (instance == null) type.putStaticFieldValue(field.getName(), value);
                        else instance.setField(field.getName(), value);
                    }
                }
            } catch (ControlFlow invalid) {
                throw engine.createException(invalid.invalidTransfer() + " in initializer");
            }
            return null;
        });
    }

    private static List<Step> ordered(ScriptClass type, boolean statics) {
        var steps = new ArrayList<Step>();
        for (var field : type.getFields().values()) {
            if (field.isStatic() == statics && field.getInitializer() != null) {
                steps.add(new Step(field.getInitializer(), field));
            }
        }
        for (var block : statics ? type.getStaticInitializers() : type.getInstanceInitializers()) {
            steps.add(new Step(block, null));
        }
        steps.sort(SOURCE_ORDER);
        return steps;
    }
}
