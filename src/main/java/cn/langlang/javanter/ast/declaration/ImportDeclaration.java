package cn.langlang.javanter.ast.declaration;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.lexer.Token;

public class ImportDeclaration extends ASTNode {
    private final String name;
    private final boolean isStatic;
    private final boolean isAsterisk;
    
    public ImportDeclaration(Token token, String name, boolean isStatic, boolean isAsterisk) {
        super(token);
        this.name = name;
        this.isStatic = isStatic;
        this.isAsterisk = isAsterisk;
    }
    
    public String getName() { return name; }
    public boolean isStatic() { return isStatic; }
    public boolean isAsterisk() { return isAsterisk; }

    /** Class or package being imported, without the trailing static member. */
    public String ownerName() {
        int dot = name.lastIndexOf('.');
        return isStatic && !isAsterisk && dot >= 0 ? name.substring(0, dot) : name;
    }

    public String memberName() {
        return isStatic && !isAsterisk ? name.substring(name.lastIndexOf('.') + 1) : null;
    }
    
    @Override
    public <R> R accept(ASTVisitor<R> visitor) {
        return visitor.visitImportDeclaration(this);
    }
}
