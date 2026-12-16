package cn.langlang.javanter.interpreter;

/**
 * A specialized, allocation-free integral function compiled from a pure script method.
 * Parameters and intermediate values travel as primitive longs instead of boxed
 * environment variables; int-typed subexpressions are narrowed at each operation.
 */
final class FastMethod {
    @FunctionalInterface
    interface LongExpr {
        long eval(long a0, long a1, long a2, long a3);
    }

    @FunctionalInterface
    interface LongCond {
        boolean test(long a0, long a1, long a2, long a3);
    }

    final int arity;
    final boolean longReturn;
    private final boolean[] longParameters;

    // Assigned once during compilation before the method is published to other threads.
    LongExpr body;

    FastMethod(int arity, boolean longReturn, boolean[] longParameters) {
        this.arity = arity;
        this.longReturn = longReturn;
        this.longParameters = longParameters.clone();
    }

    boolean longParameter(int index) {
        return longParameters[index];
    }

    boolean longReturn() {
        return longReturn;
    }

    long invoke(long a0, long a1, long a2, long a3) {
        return body.eval(a0, a1, a2, a3);
    }
}
