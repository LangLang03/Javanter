package cn.langlang.javanter.runtime.exception;

public final class ReturnException extends ControlFlow {
    private final Object value;
    
    public ReturnException(Object value) {
        this.value = value;
    }
    
    public Object getValue() { return value; }
}
