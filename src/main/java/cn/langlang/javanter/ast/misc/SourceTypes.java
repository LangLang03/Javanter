package cn.langlang.javanter.ast.misc;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.type.Type;
import java.util.*;
import java.util.function.Predicate;

/** Lexical type names shared by static analysis and declaration linking. */
public final class SourceTypes {
    private final String pkg;
    private final Map<String, String> imports = new LinkedHashMap<>();
    private final Set<String> packages = new LinkedHashSet<>();

    public SourceTypes(CompilationUnit unit) {
        pkg = unit.getPackageDeclaration() == null ? "" : unit.getPackageDeclaration().getName();
        for (var imp : unit.getImports()) {
            if (imp.isStatic()) continue;
            String name = imp.getName();
            if (imp.isAsterisk()) packages.add(name);
            else imports.putIfAbsent(name.substring(name.lastIndexOf('.') + 1), name);
        }
    }

    public String packageName() { return pkg; }
    public String qualify(String name) { return pkg.isEmpty() ? name : pkg + "." + name; }
    public String imported(String name) { return imports.get(name); }
    public Set<String> packages() { return Collections.unmodifiableSet(packages); }

    public String resolve(String name, Predicate<String> known) {
        int dot = name.indexOf('.');
        String owner = dot < 0 ? name : name.substring(0, dot);
        String imported = imports.get(owner);
        if (imported != null) return imported + name.substring(owner.length());
        if (!pkg.isEmpty() && known.test(qualify(name))) return qualify(name);
        for (String wildcard : packages) {
            String candidate = wildcard + "." + name;
            if (known.test(candidate)) return candidate;
        }
        return name;
    }

    public static List<Type> parents(TypeDeclaration type) {
        if (type instanceof ClassDeclaration cls) {
            List<Type> parents = new ArrayList<>();
            if (cls.getSuperClass() != null) parents.add(cls.getSuperClass());
            parents.addAll(cls.getInterfaces());
            return parents;
        }
        if (type instanceof InterfaceDeclaration iface) return iface.getExtendsInterfaces();
        if (type instanceof EnumDeclaration enumeration) return enumeration.getInterfaces();
        if (type instanceof RecordDeclaration record) return record.getImplementsInterfaces();
        return List.of();
    }

    public static List<TypeDeclaration> nested(TypeDeclaration type) {
        if (type instanceof ClassDeclaration cls) return cls.getNestedTypes();
        if (type instanceof InterfaceDeclaration iface) return iface.getNestedTypes();
        if (type instanceof EnumDeclaration enumeration) return enumeration.getNestedTypes();
        if (type instanceof RecordDeclaration record) return record.getNestedTypes();
        return List.of();
    }
}
