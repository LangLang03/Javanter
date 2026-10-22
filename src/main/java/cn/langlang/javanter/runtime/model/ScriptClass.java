package cn.langlang.javanter.runtime.model;

import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.declaration.TypeDeclaration;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.runtime.ExecutionContext;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.generics.*;
import cn.langlang.javanter.runtime.nativesupport.NativeMethod;
import java.util.*;
import java.util.function.BiFunction;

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
    private static final int MATCH_SCORE_EXACT = 3;
    private static final int MATCH_SCORE_WIDENING = 2;
    private static final int MATCH_SCORE_COMPATIBLE = 1;
    private static final int MATCH_SCORE_NONE = -1;
    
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
    private boolean initialized;
    private ScriptClass enclosingClass;
    
    private List<TypeParameter> typeParameters;
    private GenericClassInfo genericInfo;
    private Map<String, GenericType> typeBindings;
    private List<Type> permittedSubtypes;
    private List<ScriptClass> nestedTypes;
    private Map<String, Object> staticFieldValues;
    private Environment environment;
    
    public ScriptClass(String name, String qualifiedName, int modifiers, 
                      ScriptClass superClass, List<ScriptClass> interfaces,
                      TypeDeclaration astNode) {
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
        this.initialized = false;
        this.typeParameters = new ArrayList<>();
        this.typeBindings = new LinkedHashMap<>();
        this.permittedSubtypes = new ArrayList<>();
        this.nestedTypes = new ArrayList<>();
        this.staticFieldValues = new LinkedHashMap<>();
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
    public boolean isInitialized() { return initialized; }
    public ScriptClass getEnclosingClass() { return enclosingClass; }
    
    public List<TypeParameter> getTypeParameters() { return Collections.unmodifiableList(typeParameters); }
    public GenericClassInfo getGenericInfo() { return genericInfo; }
    public Map<String, GenericType> getTypeBindings() { return typeBindings; }
    public List<Type> getPermittedSubtypes() { return Collections.unmodifiableList(permittedSubtypes); }
    public void setPermittedSubtypes(List<Type> permittedSubtypes) { this.permittedSubtypes = permittedSubtypes != null ? permittedSubtypes : new ArrayList<>(); }
    public List<ScriptClass> getNestedTypes() { return Collections.unmodifiableList(nestedTypes); }
    public void addNestedType(ScriptClass nestedType) { if (nestedType != null) nestedTypes.add(nestedType); }
    public Map<String, Object> getStaticFieldValues() { return Collections.unmodifiableMap(staticFieldValues); }
    public Environment getEnvironment() { return environment; }
    public void setEnvironment(Environment environment) { this.environment = environment; }
    
    public void setInitialized(boolean initialized) {
        this.initialized = initialized;
    }
    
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
        ScriptClass copy = new ScriptClass(name, qualifiedName, modifiers, superClass, interfaces, astNode);
        copy.fields.putAll(this.fields);
        // Copy the method groups so that adding methods to the generic copy does not
        // mutate the original class (previously the same List instances were shared).
        for (Map.Entry<String, List<ScriptMethod>> entry : this.methods.entrySet()) {
            copy.methods.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        copy.constructors.addAll(this.constructors);
        copy.staticInitializers.addAll(this.staticInitializers);
        copy.instanceInitializers.addAll(this.instanceInitializers);
        copy.initialized = this.initialized;
        copy.enclosingClass = this.enclosingClass;
        // Never share the mutable type-parameter list with the original class.
        copy.typeParameters = new ArrayList<>(this.typeParameters);
        copy.genericInfo = this.genericInfo;
        copy.typeBindings.putAll(this.typeBindings);
        if (bindings != null) {
            copy.typeBindings.putAll(bindings);
        }
        copy.staticFieldValues.putAll(this.staticFieldValues);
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
    
    public ScriptClass createInnerClass(String name, int modifiers) {
        String qualifiedName = this.qualifiedName + "$" + name;
        ScriptClass innerClass = new ScriptClass(name, qualifiedName, modifiers, null, new ArrayList<>(), null);
        innerClass.setEnclosingClass(this);
        nestedTypes.add(innerClass);
        return innerClass;
    }
    
    public ScriptClass createInnerClass(String name, int modifiers, ScriptClass superClass) {
        String qualifiedName = this.qualifiedName + "$" + name;
        ScriptClass innerClass = new ScriptClass(name, qualifiedName, modifiers, superClass, new ArrayList<>(), null);
        innerClass.setEnclosingClass(this);
        nestedTypes.add(innerClass);
        return innerClass;
    }
    
    public ScriptClass createInnerClass(String name, int modifiers, ScriptClass superClass, List<ScriptClass> interfaces) {
        String qualifiedName = this.qualifiedName + "$" + name;
        ScriptClass innerClass = new ScriptClass(name, qualifiedName, modifiers, superClass, interfaces, null);
        innerClass.setEnclosingClass(this);
        nestedTypes.add(innerClass);
        return innerClass;
    }
    
    public ScriptClass registerInnerClass(String name, int modifiers) {
        if (environment == null) {
            throw new IllegalStateException("Environment not set. Use registerClass() to create classes with environment.");
        }
        ScriptClass innerClass = this.createInnerClass(name, modifiers);
        innerClass.setEnvironment(environment);
        environment.defineClass(name, innerClass);
        environment.defineClass(innerClass.getQualifiedName(), innerClass);
        return innerClass;
    }
    
    public ScriptClass registerInnerClass(String name, int modifiers, ScriptClass superClass) {
        if (environment == null) {
            throw new IllegalStateException("Environment not set. Use registerClass() to create classes with environment.");
        }
        ScriptClass innerClass = this.createInnerClass(name, modifiers, superClass);
        innerClass.setEnvironment(environment);
        environment.defineClass(name, innerClass);
        environment.defineClass(innerClass.getQualifiedName(), innerClass);
        return innerClass;
    }
    
    public ScriptClass registerInnerClass(String name, int modifiers, ScriptClass superClass, List<ScriptClass> interfaces) {
        if (environment == null) {
            throw new IllegalStateException("Environment not set. Use registerClass() to create classes with environment.");
        }
        ScriptClass innerClass = this.createInnerClass(name, modifiers, superClass, interfaces);
        innerClass.setEnvironment(environment);
        environment.defineClass(name, innerClass);
        environment.defineClass(innerClass.getQualifiedName(), innerClass);
        return innerClass;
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
    
    public boolean isSealed() { return (modifiers & cn.langlang.javanter.ast.misc.Modifier.SEALED) != 0; }
    
    public boolean isNonSealed() { return (modifiers & cn.langlang.javanter.ast.misc.Modifier.NON_SEALED) != 0; }
    
    public boolean isRecord() { return (modifiers & cn.langlang.javanter.ast.misc.Modifier.RECORD) != 0; }
    
    public ScriptField getField(String name) {
        ScriptField field = fields.get(name);
        if (field == null && superClass != null) {
            return superClass.getField(name);
        }
        return field;
    }
    
    // Overload resolution lives in MethodResolver (single cohesive component);
    // these methods keep the historical ScriptClass API stable.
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
        if (this == other) return true;
        if (other == null) return false;
        
        Set<ScriptClass> visited = new HashSet<>();
        return isAssignableFromHelper(other, visited);
    }
    
    private boolean isAssignableFromHelper(ScriptClass other, Set<ScriptClass> visited) {
        if (this == other) return true;
        if (other == null || visited.contains(other)) return false;
        
        visited.add(other);
        
        if (other.superClass != null) {
            if (isAssignableFromHelper(other.superClass, visited)) {
                return true;
            }
        }
        
        for (ScriptClass iface : other.interfaces) {
            if (isAssignableFromHelper(iface, visited)) {
                return true;
            }
            
            if (iface.superClass != null) {
                if (isAssignableFromHelper(iface.superClass, visited)) {
                    return true;
                }
            }
            
            for (ScriptClass extendedIface : iface.interfaces) {
                if (isAssignableFromHelper(extendedIface, visited)) {
                    return true;
                }
            }
        }
        
        return false;
    }
    
    public boolean isInstance(Object obj) {
        if (obj == null) return false;
        
        if (obj instanceof RuntimeObject) {
            RuntimeObject runtimeObj = (RuntimeObject) obj;
            return isAssignableFrom(runtimeObj.getScriptClass());
        }
        
        String typeName = this.name;
        if (typeName.equals("Object") || typeName.equals("java.lang.Object")
                || qualifiedName.equals("java.lang.Object")) {
            return true;
        }

        Class<?> objClass = obj.getClass();
        if (TypeMatcher.isHostTypeMatch(objClass, typeName)
                || TypeMatcher.isHostTypeMatch(objClass, qualifiedName)) {
            return true;
        }

        // Resolve the (possibly host) type by name and delegate to the JVM.
        Class<?> targetClass = TypeMatcher.resolveHostClass(qualifiedName);
        return targetClass != null && targetClass.isInstance(obj);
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
    
    public ScriptClass registerMethod(String methodName, BiFunction<Object, Object[], Object> implementation) {
        return registerMethod(methodName, Modifier.PUBLIC, implementation);
    }
    
    public ScriptClass registerMethod(String methodName, int modifiers, BiFunction<Object, Object[], Object> implementation) {
        NativeMethod method = NativeMethod.createVarArgs(methodName, modifiers, "Object", this, implementation);
        this.addMethod(method);
        return this;
    }
    
    public ScriptClass registerMethod(String methodName, int modifiers, String returnType, 
                                      String[] paramTypes, String[] paramNames,
                                      BiFunction<Object, Object[], Object> implementation) {
        NativeMethod method = NativeMethod.create(methodName, modifiers, returnType, paramTypes, paramNames, this, implementation);
        this.addMethod(method);
        return this;
    }
    
    public ScriptClass registerStaticMethod(String methodName, BiFunction<Object, Object[], Object> implementation) {
        return registerMethod(methodName, Modifier.PUBLIC | Modifier.STATIC, implementation);
    }
    
    public ScriptClass registerStaticMethod(String methodName, int modifiers, BiFunction<Object, Object[], Object> implementation) {
        return registerMethod(methodName, modifiers | Modifier.STATIC, implementation);
    }
    
    public ScriptClass registerConstructor(BiFunction<Object, Object[], Object> implementation) {
        return registerConstructor(Modifier.PUBLIC, implementation);
    }
    
    public ScriptClass registerConstructor(int modifiers, BiFunction<Object, Object[], Object> implementation) {
        NativeMethod constructor = new NativeMethod(this.name, modifiers, 
            new Type(null, this.name, new ArrayList<>(), 0, new ArrayList<>()), 
            new ArrayList<>(), false, this, true, implementation);
        this.addConstructor(constructor);
        return this;
    }
    
    public ScriptClass registerField(String fieldName, Object value) {
        return registerField(fieldName, Modifier.PUBLIC, value);
    }
    
    public ScriptClass registerField(String fieldName, int modifiers, Object value) {
        Type fieldType = new Type(null, value != null ? value.getClass().getSimpleName() : "Object", 
                                 new ArrayList<>(), 0, new ArrayList<>());
        ScriptField field = new ScriptField(fieldName, modifiers, fieldType, null, this);
        this.addField(field);
        
        if ((modifiers & Modifier.STATIC) != 0) {
            this.staticFieldValues.put(fieldName, value);
        }
        return this;
    }
    
    public ScriptClass registerStaticField(String fieldName, Object value) {
        return registerField(fieldName, Modifier.PUBLIC | Modifier.STATIC, value);
    }
    
    public ScriptClass registerStaticField(String fieldName, int modifiers, Object value) {
        return registerField(fieldName, modifiers | Modifier.STATIC, value);
    }
    
    /**
     * Invokes a static method on this class.
     *
     * @param methodName The name of the static method to invoke
     * @param args The arguments to pass to the method
     * @return The result of the method invocation
     * @throws RuntimeException if no interpreter is available or method is not found
     */
    public Object invokeStaticMethod(String methodName, List<Object> args) {
        ExecutionContext context = RuntimeObject.getCurrentContext();
        if (context == null) {
            throw new RuntimeException("No execution context available for static method invocation");
        }

        List<Object> effectiveArgs = args != null ? args : Collections.emptyList();
        ScriptMethod method = getMethod(methodName, effectiveArgs);
        if (method == null) {
            throw new RuntimeException("Static method " + methodName + " not found in class " + name);
        }
        
        if (!method.isStatic()) {
            throw new RuntimeException("Method " + methodName + " is not static");
        }
        
        // Native and script methods go through the same execution-context entry point.
        return context.invokeMethod(null, method, effectiveArgs);
    }
    
    /**
     * Invokes a static method on this class with varargs.
     *
     * @param methodName The name of the static method to invoke
     * @param args The arguments to pass to the method
     * @return The result of the method invocation
     * @throws RuntimeException if no interpreter is available or method is not found
     */
    public Object invokeStaticMethod(String methodName, Object... args) {
        List<Object> argList = args != null ? Arrays.asList(args) : Collections.emptyList();
        return invokeStaticMethod(methodName, argList);
    }
}
