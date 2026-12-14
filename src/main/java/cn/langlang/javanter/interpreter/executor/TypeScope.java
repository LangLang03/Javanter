package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import java.util.Map;
import java.util.function.Consumer;

/** A source-local symbol table. Nested declarations never publish an unqualified alias. */
record TypeScope(Environment symbols, String file, String prefix, ScriptClass enclosing,
                 Map<String, ScriptClass> exports, Consumer<Runnable> enumInitializers) {
    String qualify(String name) {
        return prefix.isEmpty() ? name : prefix + "." + name;
    }

    TypeScope nested(ScriptClass owner) {
        return new TypeScope(symbols, file, owner.getQualifiedName(), owner, exports, enumInitializers);
    }

    void register(ScriptClass type) {
        type.setSourceName(file);
        publish(type.getQualifiedName(), type);
        if (enclosing != null) {
            type.setEnclosingClass(enclosing);
            enclosing.addNestedType(type);
        } else if (!type.getName().equals(type.getQualifiedName())) {
            publish(type.getName(), type);
        }
    }

    private void publish(String name, ScriptClass type) {
        if (exports.putIfAbsent(name, type) != null) {
            throw new IllegalArgumentException("Duplicate type: " + name);
        }
        symbols.defineClass(name, type);
    }
}
