package cn.langlang.javanter.runtime.exception;

import java.util.Objects;

public class InterpreterStackTraceElement {
    private final String className;
    private final String methodName;
    private final String fileName;
    private final int lineNumber;
    
    public InterpreterStackTraceElement(String className, String methodName, String fileName, int lineNumber) {
        this.className = className;
        this.methodName = methodName;
        this.fileName = fileName;
        this.lineNumber = lineNumber;
    }
    
    public String getClassName() {
        return className;
    }
    
    public String getMethodName() {
        return methodName;
    }
    
    public String getFileName() {
        return fileName;
    }
    
    public int getLineNumber() {
        return lineNumber;
    }

    /**
     * Converts this script frame to a host {@link StackTraceElement} so that script
     * stack traces can be propagated through host APIs without losing the frames.
     */
    public StackTraceElement toJavaStackTraceElement() {
        return new StackTraceElement(
                className != null ? className : "<unknown>",
                methodName != null ? methodName : "<unknown>",
                fileName,
                lineNumber);
    }
    
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("\tat ");
        if (className != null && !className.isEmpty()) {
            sb.append(className);
            if (methodName != null && !methodName.isEmpty()) {
                sb.append(".").append(methodName);
            }
        }
        if (fileName != null && !fileName.isEmpty()) {
            sb.append("(").append(fileName);
            if (lineNumber > 0) {
                sb.append(":").append(lineNumber);
            }
            sb.append(")");
        } else {
            sb.append("(Unknown Source)");
        }
        return sb.toString();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof InterpreterStackTraceElement)) {
            return false;
        }
        InterpreterStackTraceElement that = (InterpreterStackTraceElement) other;
        return lineNumber == that.lineNumber
                && Objects.equals(className, that.className)
                && Objects.equals(methodName, that.methodName)
                && Objects.equals(fileName, that.fileName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(className, methodName, fileName, lineNumber);
    }
}
