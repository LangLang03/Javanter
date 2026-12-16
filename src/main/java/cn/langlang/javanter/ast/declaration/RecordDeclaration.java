package cn.langlang.javanter.ast.declaration;

import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.lexer.Token;
import java.util.*;

public class RecordDeclaration extends TypeDeclaration {
    private final List<RecordComponent> components;
    private final List<Type> implementsInterfaces;
    private final List<MethodDeclaration> methods;
    private final List<FieldDeclaration> staticFields;
    private final List<TypeDeclaration> nestedTypes;
    private final List<ConstructorDeclaration> constructors;
    private final List<InitializerBlock> initializers;
    
    public RecordDeclaration(Token token, String name, int modifiers,
                            List<Annotation> annotations,
                            List<TypeParameter> typeParameters,
                            List<RecordComponent> components,
                            List<Type> implementsInterfaces,
                            List<MethodDeclaration> methods,
                            List<FieldDeclaration> staticFields,
                            List<TypeDeclaration> nestedTypes) {
        this(token, name, modifiers, annotations, typeParameters, components,
                implementsInterfaces, methods, staticFields, nestedTypes, new ArrayList<>());
    }

    public RecordDeclaration(Token token, String name, int modifiers,
                            List<Annotation> annotations,
                            List<TypeParameter> typeParameters,
                            List<RecordComponent> components,
                            List<Type> implementsInterfaces,
                            List<MethodDeclaration> methods,
                            List<FieldDeclaration> staticFields,
                            List<TypeDeclaration> nestedTypes,
                            List<ConstructorDeclaration> constructors) {
        this(token, name, modifiers, annotations, typeParameters, components, implementsInterfaces,
                methods, staticFields, nestedTypes, constructors, new ArrayList<>());
    }

    public RecordDeclaration(Token token, String name, int modifiers,
                            List<Annotation> annotations,
                            List<TypeParameter> typeParameters,
                            List<RecordComponent> components,
                            List<Type> implementsInterfaces,
                            List<MethodDeclaration> methods,
                            List<FieldDeclaration> staticFields,
                            List<TypeDeclaration> nestedTypes,
                            List<ConstructorDeclaration> constructors,
                            List<InitializerBlock> initializers) {
        super(token, name, modifiers, annotations, typeParameters);
        this.initializers = initializers != null ? initializers : new ArrayList<>();
        this.components = components != null ? components : new ArrayList<>();
        this.implementsInterfaces = implementsInterfaces != null ? implementsInterfaces : new ArrayList<>();
        this.methods = methods != null ? methods : new ArrayList<>();
        this.staticFields = staticFields != null ? staticFields : new ArrayList<>();
        this.nestedTypes = nestedTypes != null ? nestedTypes : new ArrayList<>();
        this.constructors = constructors != null ? constructors : new ArrayList<>();
    }
    
    public List<RecordComponent> getComponents() { return components; }
    public List<Type> getImplementsInterfaces() { return implementsInterfaces; }
    public List<MethodDeclaration> getMethods() { return methods; }
    public List<FieldDeclaration> getStaticFields() { return staticFields; }
    public List<TypeDeclaration> getNestedTypes() { return nestedTypes; }
    /** Explicit canonical/compact constructors (empty when generated). */
    public List<ConstructorDeclaration> getConstructors() { return constructors; }
    public List<InitializerBlock> getInitializers() { return initializers; }
    
    @Override
    public <R> R accept(ASTVisitor<R> visitor) {
        return visitor.visitRecordDeclaration(this);
    }
    
    public static class RecordComponent {
        private final List<Annotation> annotations;
        private final Type type;
        private final String name;
        private final List<Annotation> componentAnnotations;
        private final boolean varArgs;
        private String javadoc;
        
        public RecordComponent(List<Annotation> annotations, Type type, String name,
                             List<Annotation> componentAnnotations) {
            this(annotations, type, name, componentAnnotations, false);
        }

        public RecordComponent(List<Annotation> annotations, Type type, String name,
                             List<Annotation> componentAnnotations, boolean varArgs) {
            this.annotations = annotations != null ? annotations : new ArrayList<>();
            this.type = type;
            this.name = name;
            this.componentAnnotations = componentAnnotations != null ? componentAnnotations : new ArrayList<>();
            this.varArgs = varArgs;
        }
        
        public List<Annotation> getAnnotations() { return annotations; }
        public Type getType() { return type; }
        public String getName() { return name; }
        public List<Annotation> getComponentAnnotations() { return componentAnnotations; }
        /** {@code record R(int... xs)} marks the last component varargs. */
        public boolean isVarArgs() { return varArgs; }
        public String getJavadoc() { return javadoc; }
        public void setJavadoc(String javadoc) { this.javadoc = javadoc; }
    }
}
