package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.ast.declaration.TypeDeclaration;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.generics.*;
import java.util.*;

/**
 * Represents a class definition during interpretation.
 *
 * <p>ScriptClass is the runtime representation of a Java class. It stores:</p>
 * <ul>
 *   <li><b>name / qualifiedName</b> - Simple and fully qualified class names</li>
 *   <li><b>modifiers</b> - Access modifiers and other flags (public, final, abstract, etc.)</li>
 *   <li><b>superClass / interfaces</b> - Inheritance hierarchy</li>
 *   <li><b>fields / methods / constructors</b> - Class members</li>
 *   <li><b>initializers</b> - Static and instance initializer blocks</li>
 *   <li><b>genericInfo / typeBindings</b> - Generic type parameters and their bindings</li>
 * </ul>
 *
 * <p>Method resolution:</p>
 * <p>Methods are resolved using a scoring system that considers:</p>
 * <ul>
 *   <li>Exact type matches (highest score)</li>
 *   <li>Assignment compatibility through inheritance</li>
 *   <li>Boxing/unboxing compatibility for primitives and wrappers</li>
 *   <li>Widening conversions for numeric types</li>
 * </ul>
 *
 * <p>Type parameter binding:</p>
 * <p>When a generic class is instantiated with type arguments,
 * the type parameters are bound to concrete types for type checking.</p>
 *
 * @see RuntimeObject
 * @see ScriptMethod
 * @see ScriptField
 * @author Javanter Development Team
 */
public class ScriptClass implements java.lang.reflect.Type {
    private final String name;
    private final String qualifiedName;
    private final int modifiers;
    private final ScriptClass superClass;
    private final List<ScriptClass> interfaces;
    private final Map<String, ScriptField> fields;
    private final Map<String, List<ScriptMethod>> methods;
    private final List<ScriptMethod> constructors;
    private final List<InitializerBlock> staticInitializers;
    private final List<InitializerBlock> instanceInitializers;
    private final TypeDeclaration astNode;
    private final ClassState state;
    private ScriptClass enclosingClass;

    private List<TypeParameter> typeParameters;
    private GenericClassInfo genericInfo;
    private Map<String, GenericType> typeBindings;
    private List<Type> permittedSubtypes;
    private List<ScriptClass> nestedTypes;
    private Environment environment;
    private String sourceName;

    public String sourceName() { return sourceName; }
    public void setSourceName(String name) { sourceName = name; }

    public cn.langlang.javanter.runtime.ExecutionContext context() {
        return environment == null ? null : environment.context();
    }

    public ScriptClass(String name, String qualifiedName, int modifiers,
                      ScriptClass superClass, List<ScriptClass> interfaces,
                      TypeDeclaration astNode) {
        this(name, qualifiedName, modifiers, superClass, interfaces, astNode, new ClassState());
    }

    private ScriptClass(String name, String qualifiedName, int modifiers, ScriptClass superClass,
                        List<ScriptClass> interfaces, TypeDeclaration astNode, ClassState state) {
        this.state = state;
        this.name = name;
        this.qualifiedName = qualifiedName;
        this.modifiers = modifiers;
        this.superClass = superClass;
        this.interfaces = interfaces != null ? interfaces : new ArrayList<>();
        this.fields = new LinkedHashMap<>();
        this.methods = new LinkedHashMap<>();
        this.constructors = new ArrayList<>();
        this.staticInitializers = new ArrayList<>();
        this.instanceInitializers = new ArrayList<>();
        this.astNode = astNode;
        this.typeParameters = new ArrayList<>();
        this.typeBindings = new LinkedHashMap<>();
        this.permittedSubtypes = new ArrayList<>();
        this.nestedTypes = new ArrayList<>();
    }

    public String getName() { return name; }
    public String getQualifiedName() { return qualifiedName; }
    public int getModifiers() { return modifiers; }
    public ScriptClass getSuperClass() { return superClass; }
    public List<ScriptClass> getInterfaces() { return interfaces; }
    public Map<String, ScriptField> getFields() { return Collections.unmodifiableMap(fields); }
    public Map<String, List<ScriptMethod>> getMethods() { return Collections.unmodifiableMap(methods); }
    public List<ScriptMethod> getConstructors() { return Collections.unmodifiableList(constructors); }
    public List<InitializerBlock> getStaticInitializers() { return Collections.unmodifiableList(staticInitializers); }
    public List<InitializerBlock> getInstanceInitializers() { return Collections.unmodifiableList(instanceInitializers); }
    public TypeDeclaration getAstNode() { return astNode; }
    public void initializeOnce(Runnable work) { state.initialize(qualifiedName, work); }
    public boolean isInitialized() { return state.isReady(); }
    public ScriptClass getEnclosingClass() { return enclosingClass; }

    public List<TypeParameter> getTypeParameters() { return Collections.unmodifiableList(typeParameters); }
    public GenericClassInfo getGenericInfo() { return genericInfo; }
    public Map<String, GenericType> getTypeBindings() { return typeBindings; }
    public List<Type> getPermittedSubtypes() { return Collections.unmodifiableList(permittedSubtypes); }
    public void setPermittedSubtypes(List<Type> permittedSubtypes) { this.permittedSubtypes = permittedSubtypes != null ? permittedSubtypes : new ArrayList<>(); }
    public List<ScriptClass> getNestedTypes() { return Collections.unmodifiableList(nestedTypes); }
    public void addNestedType(ScriptClass nestedType) { if (nestedType != null) nestedTypes.add(nestedType); }
    public Map<String, Object> getStaticFieldValues() { return Collections.unmodifiableMap(state.fields); }
    public Object staticValue(String name) { return state.fields.get(name); }
    public void putStaticFieldValue(String name, Object value) { state.fields.put(name, value); }

    public Environment getEnvironment() { return environment; }
    public void setEnvironment(Environment environment) { this.environment = environment; }

    public void setEnclosingClass(ScriptClass enclosingClass) {
        this.enclosingClass = enclosingClass;
    }

    public void setTypeParameters(List<TypeParameter> typeParameters) {
        this.typeParameters = typeParameters != null ? new ArrayList<>(typeParameters) : new ArrayList<>();
    }

    public void setGenericInfo(GenericClassInfo genericInfo) {
        this.genericInfo = genericInfo;
    }

    public void bindTypeParameter(String name, GenericType type) {
        typeBindings.put(name, type);
        if (genericInfo != null) {
            genericInfo.bindTypeVariable(name, type);
        }
    }

    public GenericType getTypeBinding(String name) {
        return typeBindings.get(name);
    }

    public boolean isGenericClass() {
        return typeParameters != null && !typeParameters.isEmpty();
    }

    public ScriptClass withTypeBindings(Map<String, GenericType> bindings) {
        ScriptClass copy = new ScriptClass(name, qualifiedName, modifiers, superClass, interfaces, astNode, state);
        copy.fields.putAll(this.fields);
        // Copy the method groups so that adding methods to the generic copy does not
        // mutate the original class (previously the same List instances were shared).
        for (Map.Entry<String, List<ScriptMethod>> entry : this.methods.entrySet()) {
            copy.methods.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        copy.constructors.addAll(this.constructors);
        copy.staticInitializers.addAll(this.staticInitializers);
        copy.instanceInitializers.addAll(this.instanceInitializers);
        copy.sourceName = sourceName;
        copy.enclosingClass = this.enclosingClass;
        // Never share the mutable type-parameter list with the original class.
        copy.typeParameters = new ArrayList<>(this.typeParameters);
        copy.genericInfo = this.genericInfo;
        copy.typeBindings.putAll(this.typeBindings);
        if (bindings != null) {
            copy.typeBindings.putAll(bindings);
        }
        copy.permittedSubtypes = new ArrayList<>(this.permittedSubtypes);
        copy.nestedTypes = new ArrayList<>(this.nestedTypes);
        copy.environment = this.environment;
        return copy;
    }

    public void addField(ScriptField field) {
        fields.put(field.getName(), field);
    }

    public void addMethod(ScriptMethod method) {
        methods.computeIfAbsent(method.getName(), k -> new ArrayList<>()).add(method);
    }

    public void addConstructor(ScriptMethod constructor) {
        constructors.add(constructor);
    }

    public void addStaticInitializer(InitializerBlock block) {
        staticInitializers.add(block);
    }

    public void addInstanceInitializer(InitializerBlock block) {
        instanceInitializers.add(block);
    }

    public ScriptClass getNestedType(String name) {
        for (ScriptClass nested : nestedTypes) {
            if (nested.getName().equals(name)) {
                return nested;
            }
        }
        return null;
    }

    public Collection<ScriptField> getAllFields() { return fields.values(); }

    public Collection<List<ScriptMethod>> getAllMethodGroups() { return methods.values(); }

    public boolean isSealed() { return (modifiers & Modifier.SEALED) != 0; }

    public boolean isNonSealed() { return (modifiers & Modifier.NON_SEALED) != 0; }

    public boolean isRecord() { return (modifiers & Modifier.RECORD) != 0; }

    public ScriptField getField(String name) {
        ScriptField field = fields.get(name);
        if (field == null && superClass != null) {
            return superClass.getField(name);
        }
        return field;
    }

    // Overload resolution lives in MethodResolver (single cohesive component); these
    // are the model-level entry points.
    public List<ScriptMethod> getMethods(String name) {
        return MethodResolver.getMethods(this, name);
    }

    public static boolean signaturesMatch(ScriptMethod first, ScriptMethod second) {
        return MethodResolver.signaturesMatch(first, second);
    }

    public ScriptMethod getMethod(String name, List<Object> args) {
        return MethodResolver.getMethod(this, name, args);
    }

    public int matchScore(ScriptMethod method, List<Object> args) {
        return MethodResolver.matchScore(method, args);
    }

    public boolean isAssignableFrom(ScriptClass other) {
        return ScriptClassHierarchy.isAssignableFrom(this, other);
    }



    public boolean isInstance(Object obj) {
        return ScriptClassHierarchy.isInstance(this, obj);
    }

    /**
     * Script classes are value-like handles for a logical class identity: several
     * copies may exist for the same declaration (generic views, re-registration,
     * inner classes). Identity must therefore be based on the qualified name, not
     * on object reference, otherwise equality/accessibility checks silently fail.
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ScriptClass)) {
            return false;
        }
        ScriptClass that = (ScriptClass) other;
        return Objects.equals(this.qualifiedName, that.qualifiedName);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(qualifiedName);
    }

}
