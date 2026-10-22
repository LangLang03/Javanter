package cn.langlang.javanter.parser;

import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.LiteralExpression;
import cn.langlang.javanter.ast.misc.CaseLabel;
import cn.langlang.javanter.ast.misc.Pattern;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.lexer.TokenType;
import java.util.ArrayList;
import java.util.List;

/**
 * Parses {@code case} / {@code default} labels, including the Java 21 pattern forms
 * ({@code case String s}, {@code case Point(int x, int y)}, {@code case null}) and
 * {@code when} guards.
 *
 * <p>Both the statement and the expression switch used to build labels inline; keeping
 * the (tricky) "is this a pattern or a constant expression?" decision in one place
 * avoids the two switches drifting apart.</p>
 */
public class CaseLabelParser {
    private final TokenReader reader;
    private final TypeParser typeParser;
    private ExpressionParser expressionParser;

    public CaseLabelParser(TokenReader reader, TypeParser typeParser) {
        this.reader = reader;
        this.typeParser = typeParser;
    }

    public void setExpressionParser(ExpressionParser expressionParser) {
        this.expressionParser = expressionParser;
    }

    public CaseLabel parse() {
        Token token = reader.peek();

        if (reader.match(TokenType.DEFAULT)) {
            return new CaseLabel(token, true, new ArrayList<>());
        }

        reader.consume(TokenType.CASE, "Expected 'case' or 'default'");

        List<Expression> values = new ArrayList<>();
        List<Pattern> patterns = new ArrayList<>();
        boolean defaultWithNull = false;

        // The case arrow must not be parsed as a lambda body (e.g. `case RED ->`
        // would otherwise become `RED ->` lambda). The first depth-0 arrow after
        // `case` is always the case arrow, so it is hidden while the label is parsed.
        int arrowIndex = findCaseArrowIndex();
        List<Token> tokens = reader.getTokens();
        Token caseArrow = arrowIndex >= 0 ? tokens.get(arrowIndex) : null;
        if (caseArrow != null) {
            tokens.set(arrowIndex, new Token(TokenType.SEMICOLON, ";", null,
                    caseArrow.getLine(), caseArrow.getColumn()));
        }
        try {
            do {
                // `case null, default ->` is the only legal way to combine `default`
                // with another label (Java 21).
                if (reader.match(TokenType.DEFAULT)) {
                    defaultWithNull = true;
                    break;
                }
                Pattern pattern = tryParsePattern();
                if (pattern != null) {
                    patterns.add(pattern);
                } else {
                    values.add(parseLabelExpression());
                }
            } while (reader.match(TokenType.COMMA));

            Expression guard = null;
            if (isWhenToken()) {
                reader.advance();
                guard = expressionParser.parseExpression();
            }

            validateLabel(token, values, patterns, guard, defaultWithNull);
            return new CaseLabel(token, defaultWithNull, values, patterns, guard);
        } finally {
            if (caseArrow != null) {
                tokens.set(arrowIndex, caseArrow);
            }
        }
    }

    /** Rejects label shapes that Java does not allow. */
    private void validateLabel(Token token, List<Expression> values, List<Pattern> patterns,
                              Expression guard, boolean defaultWithNull) {
        if (patterns.size() > 1) {
            throw new Parser.ParseError(token,
                    "Multiple patterns in one case label are not allowed; use one label per pattern");
        }
        if (!patterns.isEmpty() && !values.isEmpty()) {
            throw new Parser.ParseError(token,
                    "A case label cannot mix patterns and constant expressions");
        }
        if (!patterns.isEmpty() && "var".equals(patterns.get(0).getType().getName())) {
            throw new Parser.ParseError(token, "'var' is not allowed in a top-level pattern");
        }
        if (guard != null && patterns.isEmpty()) {
            throw new Parser.ParseError(token, "A 'when' guard is only allowed on pattern labels");
        }
        int nullValues = 0;
        for (Expression value : values) {
            if (value instanceof LiteralExpression
                    && ((LiteralExpression) value).getValue() == null) {
                nullValues++;
            }
        }
        if (nullValues > 1) {
            throw new Parser.ParseError(token, "Duplicate 'null' case label");
        }
        if (defaultWithNull) {
            if (!patterns.isEmpty() || values.size() != 1 || nullValues != 1 || guard != null) {
                throw new Parser.ParseError(token,
                        "'default' can only be combined with 'null' (case null, default)");
            }
            return;
        }
        if (nullValues == 1 && values.size() > 1) {
            throw new Parser.ParseError(token, "'null' cannot be combined with other constant labels");
        }
    }

    /** True for a pattern matching every non-null value (e.g. `case Object o`). */
    public static boolean isUnconditional(CaseLabel label) {
        if (label == null || label.hasGuard() || label.getPatterns().size() != 1) {
            return false;
        }
        Pattern pattern = label.getPatterns().get(0);
        if (pattern.isRecordPattern() || pattern.getType() == null) {
            return false;
        }
        String name = pattern.getType().getName();
        return "Object".equals(name) || "java.lang.Object".equals(name);
    }

    /**
     * Cross-label validation for one switch: a default label may appear only once,
     * and an unconditional pattern must be the last label (it dominates everything,
     * so Java forbids combining it with a default).
     */
    public static void validateCaseList(List<CaseLabel> labels) {
        boolean sawDefault = false;
        for (int i = 0; i < labels.size(); i++) {
            CaseLabel label = labels.get(i);
            if (label.isDefault()) {
                if (sawDefault) {
                    throw new Parser.ParseError(label.getToken(), "Duplicate 'default' label");
                }
                sawDefault = true;
            }
            if (isUnconditional(label)) {
                if (sawDefault) {
                    throw new Parser.ParseError(label.getToken(),
                            "An unconditional pattern cannot be combined with 'default'");
                }
                if (i != labels.size() - 1) {
                    throw new Parser.ParseError(label.getToken(),
                            "An unconditional pattern must be the last case label");
                }
            }
        }
    }

    private boolean isWhenToken() {
        return reader.check(TokenType.IDENTIFIER) && "when".equals(reader.peek().getLexeme());
    }

    /** Index of the case arrow after the guard start, or -1 for colon-form labels. */
    private int findCaseArrowIndex() {
        List<Token> tokens = reader.getTokens();
        int depth = 0;
        for (int i = reader.getCurrentPosition(); i < tokens.size(); i++) {
            TokenType type = tokens.get(i).getType();
            if (type == TokenType.LPAREN || type == TokenType.LBRACKET
                    || type == TokenType.LBRACE) {
                depth++;
            } else if (type == TokenType.RPAREN || type == TokenType.RBRACKET
                    || type == TokenType.RBRACE) {
                if (depth == 0) {
                    return -1;
                }
                depth--;
            } else if (type == TokenType.ARROW && depth == 0) {
                return i;
            } else if (type == TokenType.EOF) {
                return -1;
            }
        }
        return -1;
    }

    private Expression parseLabelExpression() {
        if (reader.match(TokenType.NULL_LITERAL)) {
            return new LiteralExpression(reader.previous(), null);
        }
        return expressionParser.parseExpression();
    }

    /**
     * Backtracking parse of one pattern. Returns {@code null} (and restores the reader)
     * when the tokens are a constant expression such as {@code Color.RED} or {@code 1}.
     */
    private Pattern tryParsePattern() {
        int save = reader.getCurrentPosition();
        try {
            Type type = parsePatternType();

            if (reader.check(TokenType.IDENTIFIER)) {
                Token name = reader.advance();
                return Pattern.typePattern(type.getToken(), type, name.getLexeme());
            }

            if (reader.match(TokenType.LPAREN)) {
                return Pattern.recordPattern(type.getToken(), type, parseRecordComponents());
            }

            reader.setCurrentPosition(save);
            return null;
        } catch (RuntimeException e) {
            // Not a type: `1`, `"text"`, a lone constant identifier, ...
            reader.setCurrentPosition(save);
            return null;
        }
    }

    private Type parsePatternType() {
        if (reader.match(TokenType.VAR)) {
            return new Type(reader.previous(), "var", new ArrayList<>(), 0, new ArrayList<>());
        }
        return typeParser.parseType();
    }

    private List<Pattern> parseRecordComponents() {
        List<Pattern> components = new ArrayList<>();
        if (!reader.check(TokenType.RPAREN)) {
            do {
                components.add(parseRecordComponent());
            } while (reader.match(TokenType.COMMA));
        }
        reader.consume(TokenType.RPAREN, "Expected ')' after record pattern components");
        return components;
    }

    private Pattern parseRecordComponent() {
        Type type = parsePatternType();
        if (reader.match(TokenType.LPAREN)) {
            return Pattern.recordPattern(type.getToken(), type, parseRecordComponents());
        }
        Token name = reader.consume(TokenType.IDENTIFIER,
                "Expected component name in record pattern");
        return Pattern.typePattern(type.getToken(), type, name.getLexeme());
    }
}
