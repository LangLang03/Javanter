package cn.langlang.javanter.ast.statement;

import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.lexer.Token;
import java.util.List;

public class ForStatement extends Statement {
    private final List<Statement> inits;
    private final Expression condition;
    private final List<Expression> updates;
    private final Statement body;
    
    public ForStatement(Token token, List<Statement> inits, Expression condition,
                       List<Expression> updates, Statement body) {
        super(token);
        this.inits = inits;
        this.condition = condition;
        this.updates = updates;
        this.body = body;
    }
    
    /** Initializers (Java allows a variable declaration or a comma-separated expression list). */
    public List<Statement> getInits() { return inits; }
    public Expression getCondition() { return condition; }
    /** Update expressions (Java allows a comma-separated list). */
    public List<Expression> getUpdates() { return updates; }
    public Statement getBody() { return body; }
    
    @Override
    public <R> R accept(ASTVisitor<R> visitor) {
        return visitor.visitForStatement(this);
    }
}
