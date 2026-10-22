package cn.langlang.javanter.ast.misc;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.lexer.Token;
import java.util.*;

/**
 * One {@code case ...} / {@code default} label.
 *
 * <p>Three kinds of labels can appear:</p>
 * <ul>
 *   <li>constant expressions (the pre-Java-21 form, also used for enum constants),
 *       including the {@code null} literal;</li>
 *   <li>Java 21 patterns ({@link Pattern}), optionally several per label
 *       ({@code case String s, Integer i ->});</li>
 *   <li>an optional {@code when} guard expression that must also be true for the
 *       label to match.</li>
 * </ul>
 */
public class CaseLabel extends ASTNode {
    private final boolean isDefault;
    private final List<Expression> values;
    private final List<Pattern> patterns;
    private final Expression guard;

    /** Pre-Java-21 constructor (constant labels, no guard). */
    public CaseLabel(Token token, boolean isDefault, List<Expression> values) {
        this(token, isDefault, values, null, null);
    }

    public CaseLabel(Token token, boolean isDefault, List<Expression> values,
                     List<Pattern> patterns, Expression guard) {
        super(token);
        this.isDefault = isDefault;
        this.values = values != null ? values : new ArrayList<>();
        this.patterns = patterns != null ? patterns : new ArrayList<>();
        this.guard = guard;
    }

    public boolean isDefault() { return isDefault; }
    public List<Expression> getValues() { return values; }
    public List<Pattern> getPatterns() { return patterns; }
    public Expression getGuard() { return guard; }

    public boolean hasPatterns() { return !patterns.isEmpty(); }
    public boolean hasGuard() { return guard != null; }

    @Override
    public <R> R accept(ASTVisitor<R> visitor) {
        return visitor.visitCaseLabel(this);
    }
}
