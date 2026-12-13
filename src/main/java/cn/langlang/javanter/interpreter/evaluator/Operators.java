package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.runtime.NumericUtils;
import java.util.Objects;
import static cn.langlang.javanter.runtime.NumericUtils.Order.*;

/** Eager binary operations. The evaluator owns short-circuiting, lvalue binding and narrowing stores. */
final class Operators {
    private Operators() {}

    static Object binary(TokenType op, Object left, Object right) {
        return switch (op) {
            case PLUS, PLUS_ASSIGN -> NumericUtils.add(left, right);
            case MINUS, MINUS_ASSIGN -> NumericUtils.subtract(left, right);
            case STAR, STAR_ASSIGN -> NumericUtils.multiply(left, right);
            case SLASH, SLASH_ASSIGN -> NumericUtils.divide(left, right);
            case PERCENT, PERCENT_ASSIGN -> NumericUtils.modulo(left, right);
            case EQ -> equal(left, right);
            case NE -> !equal(left, right);
            case LT -> NumericUtils.compare(left, right) == LESS;
            case GT -> NumericUtils.compare(left, right) == GREATER;
            case LE -> {
                var order = NumericUtils.compare(left, right);
                yield order == LESS || order == EQUAL;
            }
            case GE -> {
                var order = NumericUtils.compare(left, right);
                yield order == GREATER || order == EQUAL;
            }
            case AMPERSAND, AND_ASSIGN -> left instanceof Boolean a && right instanceof Boolean b
                    ? a & b : NumericUtils.bitwiseAnd(left, right);
            case PIPE, OR_ASSIGN -> left instanceof Boolean a && right instanceof Boolean b
                    ? a | b : NumericUtils.bitwiseOr(left, right);
            case CARET, XOR_ASSIGN -> left instanceof Boolean a && right instanceof Boolean b
                    ? a ^ b : NumericUtils.bitwiseXor(left, right);
            case LSHIFT, LSHIFT_ASSIGN -> NumericUtils.leftShift(left, right);
            case RSHIFT, RSHIFT_ASSIGN -> NumericUtils.rightShift(left, right);
            case URSHIFT, URSHIFT_ASSIGN -> NumericUtils.unsignedRightShift(left, right);
            default -> throw new IllegalArgumentException("Unknown binary operator: " + op);
        };
    }

    static boolean equal(Object left, Object right) {
        if (NumericUtils.isNumeric(left) && NumericUtils.isNumeric(right)) {
            return NumericUtils.compare(left, right) == EQUAL;
        }
        return Objects.equals(left, right);
    }
}
