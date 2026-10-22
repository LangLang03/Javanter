package cn.langlang.javanter.ast.misc;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.lexer.Token;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A Java 21 pattern appearing in a switch case label.
 *
 * <p>Two forms are supported:</p>
 * <ul>
 *   <li><b>type pattern</b>: {@code case String s ->} - matches when the selector is
 *       an instance of the type and binds it to {@code s};</li>
 *   <li><b>record pattern</b>: {@code case Point(int x, int y) ->} - additionally
 *       deconstructs the record and recursively matches its components.</li>
 * </ul>
 */
public class Pattern extends ASTNode {
    private final Type type;
    private final String variableName;
    private final List<Pattern> components;
    private final boolean recordPattern;

    private Pattern(Token token, Type type, String variableName,
                    List<Pattern> components, boolean recordPattern) {
        super(token);
        this.type = type;
        this.variableName = variableName;
        this.components = components != null ? components : new ArrayList<>();
        this.recordPattern = recordPattern;
    }

    /** Creates a type pattern such as {@code String s}. */
    public static Pattern typePattern(Token token, Type type, String variableName) {
        return new Pattern(token, type, variableName, new ArrayList<>(), false);
    }

    /** Creates a record deconstruction pattern such as {@code Point(int x, int y)}. */
    public static Pattern recordPattern(Token token, Type type, List<Pattern> components) {
        return new Pattern(token, type, null, components, true);
    }

    public Type getType() { return type; }

    public String getVariableName() { return variableName; }

    public List<Pattern> getComponents() {
        return recordPattern ? Collections.unmodifiableList(components) : Collections.emptyList();
    }

    public boolean isRecordPattern() { return recordPattern; }

    @Override
    public <R> R accept(ASTVisitor<R> visitor) {
        return visitor.visitPattern(this);
    }
}
