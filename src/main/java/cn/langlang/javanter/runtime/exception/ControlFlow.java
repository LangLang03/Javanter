package cn.langlang.javanter.runtime.exception;

/** Internal unwinding signals never enter a script catch clause or capture JVM stacks. */
public abstract sealed class ControlFlow extends RuntimeException
        permits BreakException, ContinueException, ReturnException, YieldException {
    ControlFlow() {
        super(null, null, false, false);
    }

    public final String invalidTransfer() {
        String keyword = this instanceof BreakException ? "break" : this instanceof ContinueException ? "continue"
                : this instanceof YieldException ? "yield" : "return";
        return "No enclosing target for '" + keyword + "'";
    }
}
