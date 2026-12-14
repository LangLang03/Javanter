package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.IdentifierExpression;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptEnum;
import cn.langlang.javanter.ast.misc.CaseLabel;
import cn.langlang.javanter.ast.misc.Pattern;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.environment.Environment;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import cn.langlang.javanter.ast.expression.SwitchExpression;
import cn.langlang.javanter.ast.statement.Statement;
import cn.langlang.javanter.ast.statement.SwitchStatement;
import cn.langlang.javanter.runtime.exception.BreakException;
import cn.langlang.javanter.runtime.exception.YieldException;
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

    private record Selection(int index, Map<String, Object> bindings) {}

    private <T> Selection select(Object value, List<T> cases, Function<T, List<CaseLabel>> labels) {
        int fallback = -1;
        for (int i = 0; i < cases.size(); i++) {
            for (var label : labels.apply(cases.get(i))) {
                if (value != null && label.isDefault()) {
                    if (fallback < 0) fallback = i;
                    continue;
                }
                var match = match(label, value);
                if (match.isMatched()) return new Selection(i, match.getBindings());
            }
        }
        if (value == null) throw new NullPointerException("Cannot switch on a null value");
        return new Selection(fallback, Map.of());
    }

    private Environment scope(Selection selected) {
        var scope = interpreter.getCurrentEnv().push();
        selected.bindings().forEach(scope::defineVariable);
        return scope;
    }

    public Object execute(SwitchStatement node) {
        var cases = node.getCases();
        var selected = select(evaluator.apply(node.getExpression()), cases, c -> List.of(c.getLabel()));
        if (selected.index() < 0) return null;
        return interpreter.inScope(scope(selected), () -> {
            try {
                for (int i = selected.index(); i < cases.size(); i++) {
                    var group = cases.get(i);
                    group.getStatements().forEach(interpreter::executeStatement);
                    if (group.isArrow()) break;
                }
            } catch (BreakException jump) {
                if (jump.getLabel() != null) throw jump;
            }
            return null;
        });
    }

    Object evaluate(SwitchExpression node) {
        Object value = evaluator.apply(node.getSelector());
        var cases = node.getCases();
        var selected = select(value, cases, SwitchExpression.SwitchCase::getLabels);
        if (selected.index() < 0) throw new IllegalArgumentException("No matching case for switch expression value: " + value);
        return interpreter.inScope(scope(selected), () -> {
            try {
                for (int i = selected.index(); i < cases.size(); i++) {
                    var group = cases.get(i);
                    if (group.getBody() instanceof Expression result) return evaluator.apply(result);
                    if (group.getBody() instanceof Statement statement) interpreter.executeStatement(statement);
                    if (group.isArrow()) break;
                }
            } catch (YieldException result) {
                return result.getValue();
            }
            throw new IllegalStateException("switch expression completed without yielding a value");
        });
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
            Object constant = null;
            if (selector instanceof RuntimeObject instance && value instanceof IdentifierExpression id) {
                var owner = instance.getScriptClass();
                if (!(owner instanceof ScriptEnum)) owner = owner.getSuperClass();
                if (owner instanceof ScriptEnum enumeration) constant = enumeration.getConstant(id.getName());
            }
            if (matchConstant(selector, constant != null ? constant : evaluator.apply(value)) && guardPasses(label, null)) {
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
        Environment scope = interpreter.getCurrentEnv().push();
        if (bindings != null) bindings.forEach(scope::defineVariable);
        return interpreter.inScope(scope, () -> interpreter.toBoolean(evaluator.apply(guard)));
    }

    /** Constant labels use the same numeric promotion as equality expressions. */
    public boolean matchConstant(Object value, Object caseValue) {
        return Operators.equal(value, caseValue);
    }
}
