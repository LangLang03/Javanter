package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.misc.CaseLabel;
import cn.langlang.javanter.ast.misc.Pattern;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.environment.Environment;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Matches a switch selector against a {@link CaseLabel}.
 *
 * <p>Single implementation for both the statement switch and the switch expression,
 * covering constant labels (including {@code null} and enum constants), Java 21
 * patterns and {@code when} guards. Guards are evaluated with the pattern's bindings
 * in scope, so {@code case Integer i when i > 10} works.</p>
 */
public final class SwitchMatcher {
    /** Result of matching one label: whether it matched plus the bound variables. */
    public static final class MatchResult {
        private static final MatchResult NO_MATCH =
                new MatchResult(false, Collections.emptyMap());

        private final boolean matched;
        private final Map<String, Object> bindings;

        private MatchResult(boolean matched, Map<String, Object> bindings) {
            this.matched = matched;
            this.bindings = bindings;
        }

        public boolean isMatched() { return matched; }

        public Map<String, Object> getBindings() { return bindings; }
    }

    private final Interpreter interpreter;
    private final PatternMatcher patternMatcher;
    private final Function<Expression, Object> evaluator;

    public SwitchMatcher(Interpreter interpreter, TypeCoercion typeCoercion,
                         Function<Expression, Object> evaluator) {
        this.interpreter = interpreter;
        this.patternMatcher = new PatternMatcher(interpreter, typeCoercion);
        this.evaluator = evaluator;
    }

    public MatchResult match(CaseLabel label, Object selector) {
        if (label == null) {
            return MatchResult.NO_MATCH;
        }

        // Null never matches a plain `default`; only `case null` (or the combined
        // `case null, default`) matches it. Callers are responsible for throwing the
        // NullPointerException required by the JLS when no label matches null.
        if (selector == null) {
            return nullValueMatches(label) ? new MatchResult(true, Collections.emptyMap())
                    : MatchResult.NO_MATCH;
        }

        if (label.isDefault()) {
            // Callers defer `default` until every non-default label had a chance.
            return new MatchResult(true, Collections.emptyMap());
        }

        for (Pattern pattern : label.getPatterns()) {
            Map<String, Object> bindings = patternMatcher.match(selector, pattern);
            if (bindings == null) {
                continue;
            }
            if (guardPasses(label, bindings)) {
                return new MatchResult(true, bindings);
            }
        }

        for (Expression value : label.getValues()) {
            if (matchConstant(selector, evaluator.apply(value)) && guardPasses(label, null)) {
                return new MatchResult(true, Collections.emptyMap());
            }
        }

        return MatchResult.NO_MATCH;
    }

    /**
     * Whether a label matches a {@code null} selector. Explicit {@code case null}
     * and the combined {@code case null, default} match; a plain {@code default} does
     * not.
     */
    public boolean nullValueMatches(CaseLabel label) {
        if (label == null) {
            return false;
        }
        for (Expression value : label.getValues()) {
            if (evaluator.apply(value) == null) {
                return true;
            }
        }
        return false;
    }

    /** Evaluates a {@code when} guard with the pattern bindings in scope. */
    private boolean guardPasses(CaseLabel label, Map<String, Object> bindings) {
        Expression guard = label.getGuard();
        if (guard == null) {
            return true;
        }
        Environment previous = interpreter.getCurrentEnv();
        Environment scope = previous.push();
        interpreter.setCurrentEnv(scope);
        try {
            if (bindings != null) {
                for (Map.Entry<String, Object> entry : bindings.entrySet()) {
                    scope.defineVariable(entry.getKey(), entry.getValue());
                }
            }
            return interpreter.toBoolean(evaluator.apply(guard));
        } finally {
            interpreter.setCurrentEnv(previous);
        }
    }

    /** Constant-label matching, shared by statements and expressions. */
    public boolean matchConstant(Object value, Object caseValue) {
        if (value == null && caseValue == null) {
            return true;
        }
        if (value == null || caseValue == null) {
            return false;
        }
        if (value instanceof String && caseValue instanceof String) {
            return value.equals(caseValue);
        }
        // Java allows char/int constants to be compared in either direction
        // (`switch (int) { case 'a': }` and `switch (char) { case 97: }`).
        if (value instanceof Character && caseValue instanceof Number) {
            return (int) (char) (Character) value == ((Number) caseValue).intValue();
        }
        if (value instanceof Number && caseValue instanceof Character) {
            return ((Number) value).intValue() == (int) (char) (Character) caseValue;
        }
        if (value instanceof Number && caseValue instanceof Number) {
            return Operators.compare(value, caseValue) == 0;
        }
        if (value instanceof Character && caseValue instanceof Character) {
            return value.equals(caseValue);
        }
        return Objects.equals(value, caseValue);
    }
}
