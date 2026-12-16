package cn.langlang.javanter.runtime.environment;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.ExecutionContext;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.function.Supplier;
import cn.langlang.javanter.runtime.ClassLoading;

/** Lexical scope. Null is a stored value, distinct from an absent variable or an inherited this. */
public final class Environment {
    private final Environment parent;
    private final ExecutionContext context;
    // Single-parameter calls, loop counters and catch blocks need only one binding.
    private Variable single;
    private Map<String, Variable> variables;
    private Map<String, ScriptClass> classes;
    private boolean captured;
    private Set<String> packages;
    private RuntimeObject thisObject;
    private ScriptClass currentClass;
    private boolean thisObjectSet;

    public Environment() { this(null, null); }

    public static Environment root(ExecutionContext owner) {
        return new Environment(null, Objects.requireNonNull(owner));
    }

    private Environment(Environment parent, ExecutionContext context) {
        this.context = context;
        this.parent = parent;
    }

    public ExecutionContext context() { return context; }
    public Environment push() { return new Environment(this, context); }


    private Variable local(String name) {
        if (single != null) return single.name.equals(name) ? single : null;
        return variables == null ? null : variables.get(name);
    }

    private void put(Variable slot) {
        if (variables == null) {
            if (single == null || single.name.equals(slot.name)) {
                single = slot;
                return;
            }
            variables = new LinkedHashMap<>();
            variables.put(single.name, single);
            single = null;
        }
        variables.put(slot.name, slot);
    }

    /** Closures can observe their enclosing locals from a different thread. */
    public Environment capture() {
        for (var scope = this; scope.parent != null && !scope.captured; scope = scope.parent) {
            scope.captured = true;
        }
        return this;
    }

    public Variable resolve(String name) {
        return resolve(name, false);
    }

    /** Only uncaptured, non-global locals may be cached across loop iterations. */
    public Variable resolvePrivateLocal(String name) {
        return resolve(name, true);
    }

    private Variable resolve(String name, boolean privateOnly) {
        for (var scope = this; scope != null; scope = scope.parent) {
            if (privateOnly && (scope.captured || scope.parent == null)) return null;
            var slot = scope.local(name);
            if (slot != null) return slot;
        }
        return null;
    }

    public Object getVariable(String name) {
        Variable slot = resolve(name);
        return slot == null ? null : slot.get();
    }

    public boolean hasVariable(String name) { return resolve(name) != null; }

    public void defineVariable(String name, Object value) {
        define(name, value, UnaryOperator.identity(), false);
    }

    public void defineVariable(String name, Object value, String type) {
        defineVariable(name, value, type, false);
    }

    public void defineVariable(String name, Object value, String type, boolean readOnly) {
        define(name, value, Variable.Coercion.of(type), readOnly);
    }

    public void define(String name, Object value, UnaryOperator<Object> converter, boolean readOnly) {
        Objects.requireNonNull(name, "name");
        var old = local(name);
        if (old != null) old.checkWritable();
        put(new Variable(name, value, converter, readOnly));
    }

    public void defineReader(String name, Supplier<Object> reader) {
        put(new Variable(Objects.requireNonNull(name), Objects.requireNonNull(reader)));
    }

    public void importPackage(String name) {
        if (packages == null) packages = new LinkedHashSet<>();
        packages.add(name);
    }

    public Class<?> importedType(String name) {
        if (name.indexOf('.') >= 0) return null;
        var slot = resolve(name);
        if (slot != null && slot.get() instanceof Class<?> type) return type;
        for (var scope = this; scope != null; scope = scope.parent) {
            if (scope.packages == null) continue;
            Class<?> result = null;
            for (String pkg : scope.packages) {
                var candidate = ClassLoading.loadClassOrNull(pkg + "." + name);
                if (candidate == null) continue;
                if (result != null && result != candidate) {
                    throw new IllegalArgumentException("Ambiguous type '" + name + "' from "
                            + result.getName() + " and " + candidate.getName());
                }
                result = candidate;
            }
            if (result != null) return result;
        }
        return null;
    }

    /** Snapshot visible lexical slots without evaluating dynamic import readers. */
    public Map<String,Object> debugLocals(Environment boundary) {
        var values = new LinkedHashMap<String,Object>();
        for (var scope = this; scope != null && scope.parent != null; scope = scope.parent) {
            if (scope.single != null && !values.containsKey(scope.single.name)) values.put(scope.single.name, scope.single.storedValue());
            if (scope.variables != null) scope.variables.forEach((name, slot) -> {
                if (!values.containsKey(name)) values.put(name, slot.storedValue());
            });
            if (scope == boundary || scope.thisObjectSet) break;
        }
        if (getThisObject() != null) values.put("this", getThisObject());
        return values;
    }

    public Map<String, Object> getLocalVariables() {
        var copy = new LinkedHashMap<String, Object>();
        if (single != null) copy.put(single.name, single.get());
        if (variables != null) variables.forEach((name, slot) -> copy.put(name, slot.get()));
        return copy;
    }

    public ScriptClass getClass(String name) {
        for (var scope = this; scope != null; scope = scope.parent) {
            if (scope.classes == null) continue;
            var type = scope.classes.get(name);
            if (type != null) return type;
        }
        return null;
    }

    public void defineClass(String name, ScriptClass scriptClass) {
        if (scriptClass.getEnvironment() == null) scriptClass.setEnvironment(this);
        if (classes == null) classes = new HashMap<>();
        classes.put(name, scriptClass);
    }

    public boolean hasClass(String name) { return getClass(name) != null; }

    public RuntimeObject getThisObject() {
        for (var scope = this; scope != null; scope = scope.parent) {
            if (scope.thisObjectSet) return scope.thisObject;
        }
        return null;
    }

    public void setThisObject(RuntimeObject thisObject) {
        this.thisObject = thisObject;
        this.thisObjectSet = true;
    }

    /**
     * Clears the local {@code this} binding so that lookups inherit {@code this} from
     * the parent environment again. Previously once set there was no way to reset it.
     */
    public void clearThisObject() {
        this.thisObject = null;
        this.thisObjectSet = false;
    }

    public ScriptClass getCurrentClass() {
        for (var scope = this; scope != null; scope = scope.parent) {
            if (scope.currentClass != null) return scope.currentClass;
        }
        return null;
    }

    public void setCurrentClass(ScriptClass type) { currentClass = type; }

    public ScriptClass registerClass(String name) {
        return registerClass(name, Modifier.PUBLIC);
    }

    public ScriptClass registerClass(String name, int modifiers) {
        return registerClass(name, modifiers, null, new ArrayList<>());
    }

    public ScriptClass registerClass(String name, int modifiers, ScriptClass superClass) {
        return registerClass(name, modifiers, superClass, new ArrayList<>());
    }

    public ScriptClass registerClass(String name, int modifiers, ScriptClass superClass, List<ScriptClass> interfaces) {
        return registerClass(name, name, modifiers, superClass, interfaces);
    }

    /**
     * Registers a class with a distinct qualified (package) name. The simple name is
     * still usable for lookups, so existing call sites keep working.
     */
    public ScriptClass registerClass(String name, String qualifiedName, int modifiers,
                                     ScriptClass superClass, List<ScriptClass> interfaces) {
        ScriptClass scriptClass = new ScriptClass(name, qualifiedName, modifiers,
                superClass, interfaces, null);
        defineClass(name, scriptClass);
        if (qualifiedName != null && !qualifiedName.equals(name)) {
            classes.put(qualifiedName, scriptClass);
        }
        return scriptClass;
    }

    public ScriptClass registerRecord(String name) {
        return registerRecord(name, Modifier.PUBLIC);
    }

    public ScriptClass registerRecord(String name, int modifiers) {
        int recordModifiers = modifiers | Modifier.FINAL | Modifier.RECORD;
        ScriptClass recordClass = new ScriptClass(name, name, recordModifiers, null, new ArrayList<>(), null);
        defineClass(name, recordClass);
        return recordClass;
    }

    public ScriptClass registerSealedClass(String name, String... permittedSubtypes) {
        return registerSealedClass(name, Modifier.PUBLIC | Modifier.SEALED, permittedSubtypes);
    }

    public ScriptClass registerSealedClass(String name, int modifiers, String... permittedSubtypes) {
        int sealedModifiers = modifiers | Modifier.SEALED;
        ScriptClass sealedClass = new ScriptClass(name, name, sealedModifiers, null, new ArrayList<>(), null);

        if (permittedSubtypes != null && permittedSubtypes.length > 0) {
            List<Type> permits = new ArrayList<>();
            for (String subtype : permittedSubtypes) {
                permits.add(new Type(null, subtype, null, 0, null));
            }
            sealedClass.setPermittedSubtypes(permits);
        }

        defineClass(name, sealedClass);
        return sealedClass;
    }
}
