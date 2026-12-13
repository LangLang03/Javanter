package cn.langlang.javanter.runtime.environment;

import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.ExecutionContext;
import cn.langlang.javanter.runtime.ValueConversions;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.function.Supplier;
import cn.langlang.javanter.runtime.ClassLoading;

/** Lexical scope. Null is a stored value, distinct from an absent variable or an inherited this. */
public final class Environment {
    private final Environment parent;
    private final ExecutionContext context;
    private final Map<String, Variable> variables = new LinkedHashMap<>();
    private final Map<String, ScriptClass> classes = new HashMap<>();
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

    public Variable resolve(String name) {
        for (var scope = this; scope != null; scope = scope.parent) {
            var slot = scope.variables.get(name);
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
        define(name, value, next -> ValueConversions.coerce(next, type), false);
    }

    public void define(String name, Object value, UnaryOperator<Object> converter, boolean readOnly) {
        Objects.requireNonNull(name, "name");
        var old = variables.get(name);
        if (old != null) old.checkWritable();
        variables.put(name, new Variable(name, value, converter, readOnly));
    }

    public void defineReader(String name, Supplier<Object> reader) {
        variables.put(name, new Variable(name, Objects.requireNonNull(reader)));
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

    public Map<String, Object> getLocalVariables() {
        var copy = new LinkedHashMap<String, Object>();
        variables.forEach((name, slot) -> copy.put(name, slot.get()));
        return copy;
    }

    public ScriptClass getClass(String name) {
        for (var scope = this; scope != null; scope = scope.parent) {
            var type = scope.classes.get(name);
            if (type != null) return type;
        }
        return null;
    }

    public void defineClass(String name, ScriptClass scriptClass) {
        if (scriptClass.getEnvironment() == null) scriptClass.setEnvironment(this);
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
        scriptClass.setEnvironment(this);
        classes.put(name, scriptClass);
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
        recordClass.setEnvironment(this);
        classes.put(name, recordClass);
        return recordClass;
    }

    public ScriptClass registerSealedClass(String name, String... permittedSubtypes) {
        return registerSealedClass(name, Modifier.PUBLIC | Modifier.SEALED, permittedSubtypes);
    }

    public ScriptClass registerSealedClass(String name, int modifiers, String... permittedSubtypes) {
        int sealedModifiers = modifiers | Modifier.SEALED;
        ScriptClass sealedClass = new ScriptClass(name, name, sealedModifiers, null, new ArrayList<>(), null);
        sealedClass.setEnvironment(this);

        if (permittedSubtypes != null && permittedSubtypes.length > 0) {
            List<Type> permits = new ArrayList<>();
            for (String subtype : permittedSubtypes) {
                permits.add(new Type(null, subtype, null, 0, null));
            }
            sealedClass.setPermittedSubtypes(permits);
        }

        classes.put(name, sealedClass);
        return sealedClass;
    }
}
