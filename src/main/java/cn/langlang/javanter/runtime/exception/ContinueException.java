package cn.langlang.javanter.runtime.exception;

public class ContinueException extends RuntimeException {
    private final String label;
    
    public ContinueException(String label) {
        this.label = label;
    }
    
    public String getLabel() { return label; }
}
