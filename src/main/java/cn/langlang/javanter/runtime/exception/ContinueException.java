package cn.langlang.javanter.runtime.exception;

public final class ContinueException extends ControlFlow {
    private final String label;
    
    public ContinueException(String label) {
        this.label = label;
    }
    
    public String getLabel() { return label; }
}
