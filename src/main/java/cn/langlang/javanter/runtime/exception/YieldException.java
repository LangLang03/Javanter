package cn.langlang.javanter.runtime.exception;

public final class YieldException extends ControlFlow {
    private final Object value;
    
    public YieldException(Object value) {
        this.value = value;
    }
    
    public Object getValue() {
        return value;
    }
}
