package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.ast.misc.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Fluent builder for native script methods.
 *
 * <p>The builder is stateful but {@link #build()} is idempotent: it caches the created
 * method and invalidates the cache when a mutator is called, so calling
 * {@code build()} followed by {@code register()} does not create two instances.</p>
 */
public class MethodBuilder {
    private final ScriptClass targetClass;
    private String name;
    private int modifiers = Modifier.PUBLIC;
    private String returnType = "void";
    private final List<String> paramTypes = new ArrayList<>();
    private final List<String> paramNames = new ArrayList<>();
    private boolean varArgs = false;
    private BiFunction<Object, Object[], Object> nativeImplementation;
    private ScriptMethod built;
    
    public MethodBuilder(ScriptClass targetClass) {
        this.targetClass = targetClass;
    }
    
    public static MethodBuilder create(ScriptClass targetClass) {
        return new MethodBuilder(targetClass);
    }
    
    public MethodBuilder name(String name) {
        this.name = name;
        invalidate();
        return this;
    }
    
    public MethodBuilder modifiers(int modifiers) {
        this.modifiers = modifiers;
        invalidate();
        return this;
    }
    
    public MethodBuilder makeStatic() {
        this.modifiers |= Modifier.STATIC;
        invalidate();
        return this;
    }
    
    public MethodBuilder returnType(String returnType) {
        this.returnType = returnType;
        invalidate();
        return this;
    }
    
    public MethodBuilder param(String type, String name) {
        this.paramTypes.add(type);
        this.paramNames.add(name);
        invalidate();
        return this;
    }
    
    public MethodBuilder params(String... typeNames) {
        for (int i = 0; i < typeNames.length; i++) {
            this.paramTypes.add(typeNames[i]);
            this.paramNames.add("arg" + i);
        }
        invalidate();
        return this;
    }
    
    public MethodBuilder varArgs(boolean varArgs) {
        this.varArgs = varArgs;
        invalidate();
        return this;
    }
    
    public MethodBuilder nativeImpl(BiFunction<Object, Object[], Object> implementation) {
        this.nativeImplementation = implementation;
        invalidate();
        return this;
    }

    private void invalidate() {
        this.built = null;
    }
    
    public ScriptMethod build() {
        if (built != null) {
            return built;
        }
        if (name == null) {
            throw new IllegalStateException("Method name is required");
        }
        // A varargs method needs a parameter to be the variable part; otherwise the
        // state would be ill-defined (varArgs flag without any parameter).
        if (varArgs && paramTypes.isEmpty()) {
            throw new IllegalStateException("Varargs method '" + name
                    + "' must declare at least one parameter");
        }

        List<ParameterDeclaration> params = new ArrayList<>();
        for (int i = 0; i < paramTypes.size(); i++) {
            boolean parameterIsVarArgs = varArgs && i == paramTypes.size() - 1;
            params.add(new ParameterDeclaration(
                null, 0,
                parseType(paramTypes.get(i)),
                paramNames.get(i),
                parameterIsVarArgs,
                new ArrayList<>()
            ));
        }
        
        ScriptMethod method = new ScriptMethod(
            name,
            modifiers,
            parseType(returnType),
            params,
            varArgs,
            null,
            targetClass,
            false,
            false,
            new ArrayList<>()
        );
        
        if (nativeImplementation != null) {
            method.setNativeImplementation(nativeImplementation);
        }

        built = method;
        return built;
    }

    /**
     * Parses a type name such as {@code int}, {@code int[]}, {@code String[][]} or
     * {@code List<String>} into an AST {@link Type} with the correct array dimensions
     * and a raw name (generics are erased for now).
     */
    static Type parseType(String typeName) {
        String raw = typeName != null ? typeName.trim() : "Object";
        int genericStart = raw.indexOf('<');
        if (genericStart >= 0) {
            raw = raw.substring(0, genericStart).trim();
        }
        int dimensions = 0;
        while (raw.endsWith("[]")) {
            dimensions++;
            raw = raw.substring(0, raw.length() - 2).trim();
        }
        return new Type(null, raw, new ArrayList<>(), dimensions, new ArrayList<>());
    }
    
    public void register() {
        targetClass.addMethod(build());
    }
}
