package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.annotation.AbstractAnnotationProcessor;
import cn.langlang.javanter.ast.declaration.ImportDeclaration;
import cn.langlang.javanter.runtime.ClassLoading;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.Callable;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptEnum;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.function.UnaryOperator;

/** A source owns its import scope. Wildcards resolve individual type names through the host loader. */
final class Imports {
    private Imports() {}

    static Environment bind(Interpreter engine, Environment globals, List<ImportDeclaration> imports,
                            List<AbstractAnnotationProcessor> processors) {
        Environment scope = globals.push();
        var explicit = new HashMap<String, String>();
        for (var declaration : imports) {
            String name = declaration.getName();
            if (declaration.isStatic()) {
                var script = globals.getClass(declaration.ownerName());
                if (script != null) bindScript(engine, scope, script, declaration.memberName());
                else bindStatic(scope, load(declaration.ownerName()), declaration.memberName());
            } else if (declaration.isAsterisk()) {
                scope.importPackage(name);
            } else {
                if (processors.stream().anyMatch(p -> p.supportsAnnotation(name))) continue;
                String simple = name.substring(name.lastIndexOf('.') + 1);
                var previous = explicit.putIfAbsent(simple, name);
                if (previous != null) {
                    if (previous.equals(name)) continue;
                    throw new IllegalArgumentException("Import conflict between " + previous + " and " + name);
                }
                var script = globals.getClass(name);
                if (script != null) scope.defineClass(simple, script);
                else scope.define(simple, load(name), UnaryOperator.identity(), true);
            }
        }
        return scope;
    }

    /** Keep imported values live. Neither binding nor lint may run a class initializer. */
    static void bindScript(Interpreter engine, Environment scope, ScriptClass owner, String member) {
        for (var type = owner; type != null; type = type.getSuperClass()) {
            type.getMethods().forEach((name, methods) -> {
                if (member != null && !member.equals(name) || methods.stream().noneMatch(ScriptMethod::isStatic)) return;
                scope.defineVariable(name, (Callable) (context, target, args) -> {
                    var method = owner.getMethod(name, args);
                    if (method == null || !method.isStatic()) throw new IllegalArgumentException("No static method " + name);
                    AccessController.checkMethodAccess(method, owner, context.getCurrentEnv());
                    engine.initializeClass(method.getDeclaringClass());
                    return engine.invokeMethod(null, method, args);
                });
            });
            type.getFields().forEach((name, field) -> {
                if (member != null && !member.equals(name) || !field.isStatic() || owner.getField(name) != field) return;
                scope.defineReader(name, () -> {
                    AccessController.checkFieldAccess(field, owner, engine.getCurrentEnv());
                    engine.initializeClass(field.getDeclaringClass());
                    return field.getDeclaringClass().staticValue(name);
                });
            });
        }
        if (owner instanceof ScriptEnum enumeration) {
            var declaration = (cn.langlang.javanter.ast.declaration.EnumDeclaration) owner.getAstNode();
            for (var constant : declaration.getConstants()) {
                String name = constant.getName();
                if (member == null || member.equals(name)) scope.defineReader(name, () -> {
                    engine.initializeClass(owner);
                    return enumeration.getConstant(name);
                });
            }
        }
    }

    private static Class<?> load(String name) {
        var type = ClassLoading.loadClassOrNull(name);
        if (type == null) throw new IllegalArgumentException("Cannot find class: '" + name + "'");
        return type;
    }

    private static void bindStatic(Environment scope, Class<?> owner, String member) {
        boolean found = false;
        for (var method : owner.getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) && (member == null || member.equals(method.getName()))) {
                scope.defineVariable(method.getName(), new ImportedMethod(owner, method.getName()));
                found = true;
            }
        }
        for (var field : owner.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && (member == null || member.equals(field.getName()))) {
                scope.defineReader(field.getName(), () -> read(field));
                found = true;
            }
        }
        if (!found && member != null) throw new IllegalArgumentException("Unknown static member " + member);
    }

    private static Object read(Field field) {
        try {
            return field.get(null);
        } catch (IllegalAccessException error) {
            throw new IllegalArgumentException("Cannot read " + field, error);
        }
    }
}
