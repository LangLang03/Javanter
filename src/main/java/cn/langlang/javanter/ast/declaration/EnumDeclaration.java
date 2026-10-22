package cn.langlang.javanter.ast.declaration;

import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.misc.EnumConstant;
import cn.langlang.javanter.lexer.Token;
import java.util.*;

public class EnumDeclaration extends TypeDeclaration {
    private final List<Type> interfaces;
    private final List<EnumConstant> constants;
    private final List<FieldDeclaration> fields;
    private final List<MethodDeclaration> methods;
    private final List<ConstructorDeclaration> constructors;
    private final List<TypeDeclaration> nestedTypes;
    private final List<InitializerBlock> initializers;
    
    public EnumDeclaration(Token token, String name, int modifiers, List<Annotation> annotations,
                          List<Type> interfaces, List<EnumConstant> constants,
                          List<FieldDeclaration> fields, List<MethodDeclaration> methods,
                          List<ConstructorDeclaration> constructors, List<TypeDeclaration> nestedTypes) {
        this(token, name, modifiers, annotations, interfaces, constants, fields, methods,
                constructors, nestedTypes, new ArrayList<>());
    }

    public EnumDeclaration(Token token, String name, int modifiers, List<Annotation> annotations,
                          List<Type> interfaces, List<EnumConstant> constants,
                          List<FieldDeclaration> fields, List<MethodDeclaration> methods,
                          List<ConstructorDeclaration> constructors, List<TypeDeclaration> nestedTypes,
                          List<InitializerBlock> initializers) {
        super(token, name, modifiers, annotations, null);
        this.initializers = initializers != null ? initializers : new ArrayList<>();
        this.interfaces = interfaces != null ? interfaces : new ArrayList<>();
        this.constants = constants != null ? constants : new ArrayList<>();
        this.fields = fields != null ? fields : new ArrayList<>();
        this.methods = methods != null ? methods : new ArrayList<>();
        this.constructors = constructors != null ? constructors : new ArrayList<>();
        this.nestedTypes = nestedTypes != null ? nestedTypes : new ArrayList<>();
    }
    
    public List<Type> getInterfaces() { return interfaces; }
    public List<EnumConstant> getConstants() { return constants; }
    public List<FieldDeclaration> getFields() { return fields; }
    public List<MethodDeclaration> getMethods() { return methods; }
    public List<ConstructorDeclaration> getConstructors() { return constructors; }
    public List<TypeDeclaration> getNestedTypes() { return nestedTypes; }
    public List<InitializerBlock> getInitializers() { return initializers; }
    
    @Override
    public <R> R accept(ASTVisitor<R> visitor) {
        return visitor.visitEnumDeclaration(this);
    }
}
