package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OperatorContractTest {
    private final JavaSession session = new JavaSession();

    @Test
    void equalityUsesBinaryNumericPromotion() {
        for (String expression : List.of("10 == 10L", "10L == 10", "!(10 != 10L)", "'A' == 65L", "65 == 'A'",
                "(byte) 10 == (short) 10", "10f == 10.0", "10L != 10.5", "16777217L == 16777216f",
                "9007199254740993L != 9007199254740992L", "9007199254740992L < 9007199254740993L",
                "0.1f != 0.1d", "null != 0", "null == null", "true != false")) {
            assertEquals(true, session.eval(expression), expression);
        }
    }

    @Test
    void unorderedComparisonsOnlySatisfyNotEqual() {
        for (String nan : List.of("Double.NaN", "Float.NaN", "(0.0 / 0.0)")) {
            for (String op : List.of("<", "<=", ">", ">=", "==", "!=")) {
                for (String expression : List.of(nan + op + "1L", "1L" + op + nan, nan + op + nan)) {
                    assertEquals(op.equals("!="), session.eval(expression), expression);
                }
            }
        }
    }

    @Test
    void signedZerosCompareEqualAndInfinitiesRemainOrdered() {
        for (String expression : List.of("-0.0 == 0.0", "0f == -0f", "0.0 <= -0.0", "-0f >= 0f",
                "!(-0f < 0f)", "!(0.0 > -0.0)", "Double.POSITIVE_INFINITY > Long.MAX_VALUE",
                "Float.NEGATIVE_INFINITY < -1L", "Float.POSITIVE_INFINITY == Double.POSITIVE_INFINITY")) {
            assertEquals(true, session.eval(expression), expression);
        }
    }

    @Test
    void booleanCompoundAssignmentsUseTheSameTruthTableAsBinaryOperators() {
        for (boolean left : List.of(false, true)) {
            for (boolean right : List.of(false, true)) {
                session.bind("a", left).bind("b", right);
                checkBoolean("&", left & right);
                checkBoolean("|", left | right);
                checkBoolean("^", left ^ right);
            }
        }
    }

    private void checkBoolean(String op, boolean expected) {
        assertEquals(expected, session.eval("a " + op + " b"));
        var result = session.snippet("boolean x = a; return x " + op + "= b;");
        assertEquals(expected, result.value());
        assertEquals(expected, result.variable("x", Boolean.class));
    }

    @Test
    void booleanCompoundsEvaluateBothSidesExactlyOnceAndReadBeforeWriting() {
        var result = session.snippet("""
                boolean[] flags = {false, true, false};
                int i = 0; int n = 0;
                flags[i++] &= ++n > 0;
                flags[i++] |= ++n > 0;
                flags[i++] ^= (flags[2] = ++n > 0);
                return flags;
                """);
        assertEquals(3, result.variable("i", Integer.class));
        assertEquals(3, result.variable("n", Integer.class));
        assertArrayEquals(new boolean[]{false, true, true}, (boolean[]) result.value());
    }

    @Test
    void integralCompoundsStillPromoteAndNarrowOnStore() {
        var result = session.snippet("byte b = 127; b ^= 128; long n = 1L; n |= 4; n &= 6; return n;");
        assertEquals((byte) -1, result.variable("b", Byte.class));
        assertEquals(4L, result.value());
    }
}
