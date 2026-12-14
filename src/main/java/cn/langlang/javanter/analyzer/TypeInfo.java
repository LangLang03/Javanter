package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.model.ScriptClass;
import java.util.*;

/** A declaration's members can be inspected without constructing or initializing a script class. */
final class TypeInfo {
    final String name;
    final TypeDeclaration declaration;
    final TypeInfo enclosing;
    final List<TypeInfo> parents = new ArrayList<>();
    final Map<String, Boolean> fields = new HashMap<>();
    final Map<String, List<Signature>> methods = new HashMap<>();

    record Signature(boolean isStatic, int count, boolean varArgs) {
        boolean accepts(int size) { return varArgs ? size >= count - 1 : size == count; }
    }

    TypeInfo(String name, TypeDeclaration type, TypeInfo enclosing) {
        this.name = name;
        this.declaration = type;
        this.enclosing = enclosing;
        if (type instanceof ClassDeclaration cls) {
            members(cls.getFields(), cls.getMethods());
        } else if (type instanceof InterfaceDeclaration iface) {
            members(iface.getConstants(), iface.getMethods());
        } else if (type instanceof RecordDeclaration record) {
            members(record.getStaticFields(), record.getMethods());
            for (var component : record.getComponents()) {
                fields.put(component.getName(), false);
                method(component.getName(), false, 0, false);
            }
        } else if (type instanceof EnumDeclaration enumeration) {
            members(enumeration.getFields(), enumeration.getMethods());
            for (var constant : enumeration.getConstants()) fields.put(constant.getName(), true);
            method("values", true, 0, false);
            method("valueOf", true, 1, false);
            method("name", false, 0, false);
            method("ordinal", false, 0, false);
        }
    }

    TypeInfo(ScriptClass loaded) {
        this(loaded.getQualifiedName(), loaded.getAstNode(), null);
        loaded.getFields().forEach((key, field) -> fields.put(key, field.isStatic()));
        loaded.getMethods().forEach((key, group) -> group.forEach(m ->
                method(key, m.isStatic(), m.getParameters().size(), m.isVarArgs())));
    }

    void members(List<FieldDeclaration> variables, List<MethodDeclaration> functions) {
        for (var field : variables) fields.put(field.getName(), declaration instanceof InterfaceDeclaration
                || (field.getModifiers() & Modifier.STATIC) != 0);
        for (var m : functions) method(m.getName(), (m.getModifiers() & Modifier.STATIC) != 0,
                m.getParameters().size(), m.isVarArgs());
    }

    private void method(String key, boolean isStatic, int count, boolean varArgs) {
        methods.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Signature(isStatic, count, varArgs));
    }

    boolean isEnumConstant(String key) {
        return declaration instanceof EnumDeclaration enumeration
                && enumeration.getConstants().stream().anyMatch(c -> c.getName().equals(key));
    }

    Boolean field(String key) {
        if (fields.containsKey(key)) return fields.get(key);
        for (var parent : parents) {
            Boolean inherited = parent.field(key);
            if (inherited != null) return inherited;
        }
        return null;
    }

    void staticMembers(Set<String> results, Set<TypeInfo> visited) {
        if (!visited.add(this)) return;
        fields.forEach((key, isStatic) -> { if (isStatic) results.add(key); });
        methods.forEach((key, group) -> { if (group.stream().anyMatch(Signature::isStatic)) results.add(key); });
        for (var parent : parents) parent.staticMembers(results, visited);
    }

    void collectMethods(String key, List<Signature> results, Set<TypeInfo> visited) {
        if (!visited.add(this)) return;
        results.addAll(methods.getOrDefault(key, List.of()));
        for (var parent : parents) parent.collectMethods(key, results, visited);
    }
}
