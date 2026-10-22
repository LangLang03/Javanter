package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.SwitchExpression;
import cn.langlang.javanter.ast.misc.CaseLabel;
import cn.langlang.javanter.ast.statement.BlockStatement;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.exception.YieldException;
import java.util.List;
import java.util.Map;

/**
 * Evaluates a Java switch <em>expression</em>: case selection (constants, Java 21
 * patterns, guards, explicit {@code null} labels), deferred {@code default} and the
 * two body forms (arrow expressions / {@code yield}, and colon fall-through).
 *
 * <p>Extracted from {@code ExpressionEvaluator} to keep that class focused on
 * expression dispatch and under the architecture page-size limit.</p>
 */
final class SwitchExpressionEvaluator {
    private final ExpressionEvaluator owner;
    private final Interpreter interpreter;
    private final TypeCoercion typeCoercion;

    SwitchExpressionEvaluator(ExpressionEvaluator owner, Interpreter interpreter,
                              TypeCoercion typeCoercion) {
        this.owner = owner;
        this.interpreter = interpreter;
        this.typeCoercion = typeCoercion;
    }

    Object evaluate(SwitchExpression node) {
        Object selectorValue = node.getSelector().accept(owner);
        List<SwitchExpression.SwitchCase> cases = node.getCases();
        SwitchMatcher matcher = new SwitchMatcher(interpreter, typeCoercion, owner::eval);

        int matchedIndex = -1;
        SwitchMatcher.MatchResult match = null;
        int defaultIndex = -1;

        if (selectorValue == null) {
            // JLS 14.11.3: only `case null` (or `case null, default`) handles null.
            for (int i = 0; i < cases.size() && matchedIndex < 0; i++) {
                for (CaseLabel label : cases.get(i).getLabels()) {
                    boolean matchedNull = label.isDefault()
                            ? matcher.nullValueMatches(label)
                            : matcher.match(label, null).isMatched();
                    if (matchedNull) {
                        matchedIndex = i;
                        break;
                    }
                }
            }
            if (matchedIndex < 0) {
                throw new NullPointerException("Cannot switch on a null value");
            }
        } else {
            // `default` may appear anywhere; it is only used after every non-default
            // label had a chance (a leading default must not short-circuit).
            for (int i = 0; i < cases.size() && matchedIndex < 0; i++) {
                for (CaseLabel label : cases.get(i).getLabels()) {
                    if (label.isDefault()) {
                        if (defaultIndex < 0) {
                            defaultIndex = i;
                        }
                        continue;
                    }
                    SwitchMatcher.MatchResult candidate = matcher.match(label, selectorValue);
                    if (candidate.isMatched()) {
                        matchedIndex = i;
                        match = candidate;
                        break;
                    }
                }
            }
            if (matchedIndex < 0) {
                matchedIndex = defaultIndex;
            }
            if (matchedIndex < 0) {
                // Java requires switch expressions to be exhaustive.
                throw new RuntimeException("No matching case for switch expression value: "
                        + selectorValue);
            }
        }

        // Java 21 pattern variables live in the case's own scope.
        Environment previous = interpreter.getCurrentEnv();
        Environment scope = previous.push();
        interpreter.setCurrentEnv(scope);
        if (match != null) {
            for (Map.Entry<String, Object> binding : match.getBindings().entrySet()) {
                scope.defineVariable(binding.getKey(), binding.getValue());
            }
        }
        interpreter.getStatementExecutor().setInSwitchExpression(true);
        try {
            SwitchExpression.SwitchCase matchedCase = cases.get(matchedIndex);
            if (matchedCase.isArrow()) {
                return evaluateArrowBody(matchedCase.getBody());
            }
            // Colon form: execute from the matched case onwards until a yield.
            for (int i = matchedIndex; i < cases.size(); i++) {
                try {
                    cases.get(i).getBody().accept(interpreter.getStatementExecutor());
                } catch (YieldException e) {
                    return e.getValue();
                }
            }
            throw new RuntimeException("switch expression completed without yielding a value");
        } finally {
            interpreter.getStatementExecutor().setInSwitchExpression(false);
            interpreter.setCurrentEnv(previous);
        }
    }

    private Object evaluateArrowBody(ASTNode body) {
        if (body instanceof Expression) {
            return ((Expression) body).accept(owner);
        }
        if (body instanceof BlockStatement) {
            try {
                body.accept(interpreter.getStatementExecutor());
            } catch (YieldException e) {
                return e.getValue();
            }
        } else if (body != null) {
            body.accept(interpreter.getStatementExecutor());
        }
        throw new RuntimeException("switch expression case completed without yielding a value");
    }
}
