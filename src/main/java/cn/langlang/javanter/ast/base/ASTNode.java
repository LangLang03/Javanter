package cn.langlang.javanter.ast.base;

import cn.langlang.javanter.lexer.Token;

public abstract class ASTNode {
    private final Token token;
    /** Javadoc comment attached to this declaration; never read during execution. */
    private String javadoc;
    
    public ASTNode(Token token) {
        this.token = token;
    }
    
    public Token getToken() { return token; }
    public int getLine() { return token.getLine(); }
    public int getColumn() { return token.getColumn(); }
    public String getJavadoc() { return javadoc; }
    public void setJavadoc(String javadoc) { this.javadoc = javadoc; }
    
    public abstract <R> R accept(ASTVisitor<R> visitor);
}
