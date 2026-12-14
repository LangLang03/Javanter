package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.annotation.AbstractAnnotationProcessor;
import cn.langlang.javanter.ast.declaration.TypeDeclaration;
import cn.langlang.javanter.ast.misc.SourceTypes;
import cn.langlang.javanter.interpreter.executor.DeclarationExecutor;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import java.util.*;

/** Stage a batch in private scopes. Only inheritance requires a particular linking order. */
final class SourceLinker {
    private record File(Interpreter.Unit unit, SourceTypes names, Environment scope) {}
    private record Declaration(TypeDeclaration type, File file) {}

    private final Interpreter engine;
    private final List<AbstractAnnotationProcessor> processors;
    private final Environment staging;
    private final Map<String, Declaration> declarations = new LinkedHashMap<>();
    private final Map<String, String> owners = new HashMap<>();
    private final Map<String, List<Environment>> aliases = new HashMap<>();
    private final Map<String, ScriptClass> linked = new LinkedHashMap<>();
    private final Set<String> visiting = new HashSet<>();
    private final List<Runnable> staticImports = new ArrayList<>();
    private final List<Runnable> enumInitializers = new ArrayList<>();

    SourceLinker(Interpreter engine, List<AbstractAnnotationProcessor> processors) {
        this.engine = engine;
        this.processors = processors;
        staging = engine.getGlobalEnv().push();
    }

    List<ScriptClass> load(List<Interpreter.Unit> units) {
        for (var unit : units) {
            var names = new SourceTypes(unit.tree());
            for (var type : unit.tree().getTypeDeclarations()) {
                String key = names.qualify(type.getName());
                index(type, key, key);
            }
        }
        for (var unit : units) prepare(unit);
        declarations.keySet().forEach(this::link);
        staticImports.forEach(Runnable::run);
        enumInitializers.forEach(Runnable::run);
        // Keep entry selection and global simple aliases in input order, even for forward references.
        var ordered = declarations.keySet().stream().map(linked::get).toList();
        linked.forEach(engine.getGlobalEnv()::defineClass);
        for (var type : ordered) engine.getGlobalEnv().defineClass(type.getName(), type);
        return ordered;
    }

    private void index(TypeDeclaration type, String key, String topLevel) {
        if (owners.putIfAbsent(key, topLevel) != null) throw new IllegalArgumentException("Duplicate type: " + key);
        for (var child : SourceTypes.nested(type)) index(child, key + "." + child.getName(), topLevel);
    }

    private void prepare(Interpreter.Unit unit) {
        var names = new SourceTypes(unit.tree());
        var imports = unit.tree().getImports().stream().filter(imp -> !owners.containsKey(imp.ownerName())).toList();
        var scope = Imports.bind(engine, staging, imports, processors);
        for (var imp : unit.tree().getImports()) {
            if (imp.isStatic() && owners.containsKey(imp.ownerName())) {
                staticImports.add(() -> Imports.bindScript(engine, scope, linked.get(imp.ownerName()), imp.memberName()));
            }
        }
        var file = new File(unit, names, scope);
        for (var type : unit.tree().getTypeDeclarations()) {
            declarations.put(names.qualify(type.getName()), new Declaration(type, file));
        }
        for (String key : owners.keySet()) {
            int dot = key.lastIndexOf('.');
            if (dot < 0) continue;
            String simple = key.substring(dot + 1);
            if (key.equals(names.resolve(simple, owners::containsKey))) {
                aliases.computeIfAbsent(key, ignored -> new ArrayList<>()).add(scope);
            }
        }
    }

    private void link(String key) {
        if (linked.containsKey(key)) return;
        if (!visiting.add(key)) throw new IllegalArgumentException("Cyclic inheritance: " + key);
        var declaration = declarations.get(key);
        var file = declaration.file;
        for (var parent : SourceTypes.parents(declaration.type)) {
            String dependency = owners.get(file.names.resolve(parent.getName(), owners::containsKey));
            if (dependency != null && !dependency.equals(key)) link(dependency);
        }
        var exports = engine.inScope(file.scope, () -> DeclarationExecutor.declare(engine, file.scope,
                file.unit.file(), file.names.packageName(), List.of(declaration.type), processors, enumInitializers::add));
        exports.forEach((name, type) -> {
            if (!name.equals(type.getQualifiedName())) return;
            linked.put(name, type);
            staging.defineClass(name, type);
            for (var target : aliases.getOrDefault(name, List.of())) target.defineClass(type.getName(), type);
        });
        visiting.remove(key);
    }
}
