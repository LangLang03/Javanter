package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.nativesupport.TypeRegistry;

record Names(Interpreter interpreter, TypeRegistry typeRegistry) {
    Object read(String name) {
        // Java resolution order for a simple name: locals/parameters (including
        // pattern bindings) shadow fields; only then fields, types and static imports.
        var variable = interpreter.getCurrentEnv().resolve(name);
        if (variable != null) return variable.get();

        if (interpreter.getCurrentEnv().hasClass(name)) {
            return interpreter.getCurrentEnv().getClass(name);
        }

        // Nested types are registered under `Outer.Inner`, so a bare simple name is
        // resolved against the current class and its enclosing chain (Java scoping).
        ScriptClass scope = interpreter.getCurrentEnv().getCurrentClass();
        while (scope != null) {
            ScriptClass nested = scope.getNestedType(name);
            if (nested == null) {
                nested = interpreter.getCurrentEnv().getClass(scope.getQualifiedName() + "." + name);
            }
            if (nested != null) {
                return nested;
            }
            scope = scope.getEnclosingClass();
        }

        RuntimeObject thisObj = interpreter.getCurrentEnv().getThisObject();
        if (thisObj != null && thisObj.hasField(name)) {
            return thisObj.getField(name);
        }

        // Static fields of the current class (and enclosing classes). Reading one is an
        // active use, so class initialization runs first.
        scope = interpreter.getCurrentEnv().getCurrentClass();
        while (scope != null) {
            ScriptField field = scope.getField(name);
            if (field != null && field.isStatic()) {
                var owner = field.getDeclaringClass() == null ? scope : field.getDeclaringClass();
                interpreter.initializeClass(owner);
                return owner.staticValue(name);
            }
            scope = scope.getEnclosingClass();
        }

        if (name.equals("PI")) return Math.PI;
        if (name.equals("E")) return Math.E;

        // Host class used as a value: method references (`String::compareTo`) and
        // class-literal style usages resolve through the type registry.
        Class<?> hostClass = typeRegistry.getClassLiteral(name);
        if (hostClass != null) {
            return hostClass;
        }

        throw new RuntimeException("Cannot resolve symbol: '" + name + "'");
    }
}
