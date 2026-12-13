package cn.langlang.javanter.runtime.exception;

public final class BreakException extends ControlFlow {
    private final String label;
    
    public BreakException(String label) {
        this.label = label;
    }
    
    public String getLabel() { return label; }
}
