package cn.langlang.javanter.ast.expression;

import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.lexer.Token;
import java.util.ArrayList;
import java.util.List;

public class CastExpression extends Expression {
    private final Type type;
    private final Expression expression;
    private final List<Type> additionalBounds;
    
    public CastExpression(Token token, Type type, Expression expression) {
        this(token, type, expression, new ArrayList<>());
    }

    /** Intersection cast: {@code (A & B) value}. */
    public CastExpression(Token token, Type type, Expression expression, List<Type> additionalBounds) {
        super(token);
        this.type = type;
        this.expression = expression;
        this.additionalBounds = additionalBounds != null ? additionalBounds : new ArrayList<>();
    }
    
    public Type getType() { return type; }
    public Expression getExpression() { return expression; }
    /** Additional bounds for intersection casts ({@code (A & B) x}); empty otherwise. */
    public List<Type> getAdditionalBounds() { return additionalBounds; }
    
    @Override
    public <R> R accept(ASTVisitor<R> visitor) {
        return visitor.visitCastExpression(this);
    }
}
