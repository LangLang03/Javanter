package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.runtime.NumericUtils;
import java.util.Objects;

/**
 * Pure binary/unary operator semantics (arithmetic, comparison, bitwise, shifts).
 *
 * <p>Kept out of {@code ExpressionEvaluator} so operator rules are testable on their
 * own and NumericUtils stays the single source of numeric promotion rules.</p>
 */
final class Operators {
    private Operators() {}

    static Object evaluateBinaryOperator(TokenType op, Object left, Object right) {
        switch (op) {
            case PLUS:
                if (left instanceof String || right instanceof String) {
                    return String.valueOf(left) + String.valueOf(right);
                }
                return NumericUtils.add(left, right);
            case MINUS:
                return NumericUtils.subtract(left, right);
            case STAR:
                return NumericUtils.multiply(left, right);
            case SLASH:
                return NumericUtils.divide(left, right);
            case PERCENT:
                return NumericUtils.modulo(left, right);
            case LT:
                return NumericUtils.compare(left, right) < 0;
            case GT:
                return NumericUtils.compare(left, right) > 0;
            case LE:
                return NumericUtils.compare(left, right) <= 0;
            case GE:
                return NumericUtils.compare(left, right) >= 0;
            case EQ:
                return Objects.equals(left, right);
            case NE:
                return !Objects.equals(left, right);
            case AMPERSAND:
                if (left instanceof Boolean && right instanceof Boolean) {
                    return (Boolean) left & (Boolean) right;
                }
                return NumericUtils.bitwiseAnd(left, right);
            case PIPE:
                if (left instanceof Boolean && right instanceof Boolean) {
                    return (Boolean) left | (Boolean) right;
                }
                return NumericUtils.bitwiseOr(left, right);
            case CARET:
                if (left instanceof Boolean && right instanceof Boolean) {
                    return (Boolean) left ^ (Boolean) right;
                }
                return NumericUtils.bitwiseXor(left, right);
            case LSHIFT:
                return NumericUtils.leftShift(left, right);
            case RSHIFT:
                return NumericUtils.rightShift(left, right);
            case URSHIFT:
                return NumericUtils.unsignedRightShift(left, right);
            default:
                throw new RuntimeException("Unknown binary operator: " + op);
        }
    }

    static Object evaluateCompoundAssignment(TokenType op, Object oldValue, Object newValue) {
        switch (op) {
            case PLUS_ASSIGN:
                if (oldValue instanceof String || newValue instanceof String) {
                    return String.valueOf(oldValue) + String.valueOf(newValue);
                }
                return NumericUtils.add(oldValue, newValue);
            case MINUS_ASSIGN:
                return NumericUtils.subtract(oldValue, newValue);
            case STAR_ASSIGN:
                return NumericUtils.multiply(oldValue, newValue);
            case SLASH_ASSIGN:
                return NumericUtils.divide(oldValue, newValue);
            case PERCENT_ASSIGN:
                return NumericUtils.modulo(oldValue, newValue);
            case AND_ASSIGN:
                return NumericUtils.bitwiseAnd(oldValue, newValue);
            case OR_ASSIGN:
                return NumericUtils.bitwiseOr(oldValue, newValue);
            case XOR_ASSIGN:
                return NumericUtils.bitwiseXor(oldValue, newValue);
            case LSHIFT_ASSIGN:
                return NumericUtils.leftShift(oldValue, newValue);
            case RSHIFT_ASSIGN:
                return NumericUtils.rightShift(oldValue, newValue);
            case URSHIFT_ASSIGN:
                return NumericUtils.unsignedRightShift(oldValue, newValue);
            default:
                throw new RuntimeException("Unknown compound assignment operator: " + op);
        }
    }

    static Object increment(Object value) {
        if (value instanceof Number || value instanceof Character) {
            return NumericUtils.increment(value);
        }
        throw new RuntimeException("Cannot increment non-numeric value");
    }

    static Object decrement(Object value) {
        if (value instanceof Number || value instanceof Character) {
            return NumericUtils.decrement(value);
        }
        throw new RuntimeException("Cannot decrement non-numeric value");
    }

    static int compare(Object left, Object right) {
        return NumericUtils.compare(left, right);
    }
}
