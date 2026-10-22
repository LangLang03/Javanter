package cn.langlang.javanter.runtime.exception;

import cn.langlang.javanter.runtime.model.ScriptClass;
import java.util.ArrayList;
import java.util.List;

public class InterpreterException extends RuntimeException {
    private final List<InterpreterStackTraceElement> interpreterStackTrace;
    private ScriptClass exceptionClass;
    
    public InterpreterException(String message) {
        super(message);
        this.interpreterStackTrace = new ArrayList<>();
    }
    
    public InterpreterException(String message, Throwable cause) {
        super(message, cause);
        this.interpreterStackTrace = new ArrayList<>();
    }
    
    public InterpreterException(String message, ScriptClass exceptionClass) {
        super(message);
        this.interpreterStackTrace = new ArrayList<>();
        this.exceptionClass = exceptionClass;
    }
    
    public InterpreterException(String message, Throwable cause, ScriptClass exceptionClass) {
        super(message, cause);
        this.interpreterStackTrace = new ArrayList<>();
        this.exceptionClass = exceptionClass;
    }
    
    public ScriptClass getExceptionClass() {
        return exceptionClass;
    }
    
    public void setExceptionClass(ScriptClass exceptionClass) {
        this.exceptionClass = exceptionClass;
    }
    
    public void addStackTraceElement(InterpreterStackTraceElement element) {
        interpreterStackTrace.add(0, element);
    }
    
    public void addStackTraceElement(String className, String methodName, String fileName, int lineNumber) {
        interpreterStackTrace.add(0, new InterpreterStackTraceElement(className, methodName, fileName, lineNumber));
    }
    
    public List<InterpreterStackTraceElement> getInterpreterStackTrace() {
        return new ArrayList<>(interpreterStackTrace);
    }
    
    @Override
    public String getMessage() {
        // Previously wrapped the message in a StringBuilder for no reason.
        return super.getMessage();
    }
    
    public String getFullStackTrace() {
        StringBuilder sb = new StringBuilder();
        sb.append("Exception in thread \"main\" ").append(this.getClass().getName());
        if (getMessage() != null) {
            sb.append(": ").append(getMessage());
        }
        sb.append("\n");
        
        for (InterpreterStackTraceElement element : interpreterStackTrace) {
            sb.append(element.toString()).append("\n");
        }

        // Suppressed exceptions of this interpreter exception.
        for (Throwable suppressed : getSuppressed()) {
            appendThrowable(sb, suppressed, "\tSuppressed: ", null);
        }

        // "Caused by" chain with host stack frames and "... N more" elision.
        Throwable cause = getCause();
        if (cause != null) {
            appendThrowable(sb, cause, "Caused by: ", null);
        }
        
        return sb.toString();
    }

    private StackTraceElement[] appendThrowable(StringBuilder sb, Throwable throwable,
                                                String caption, StackTraceElement[] enclosingTrace) {
        sb.append(caption).append(throwable.getClass().getName());
        if (throwable.getMessage() != null) {
            sb.append(": ").append(throwable.getMessage());
        }
        sb.append("\n");

        StackTraceElement[] trace = throwable.getStackTrace();
        int lastFrame = trace.length - 1;
        int enclosingFrame = enclosingTrace != null ? enclosingTrace.length - 1 : -1;
        while (lastFrame >= 0 && enclosingFrame >= 0
                && trace[lastFrame].equals(enclosingTrace[enclosingFrame])) {
            lastFrame--;
            enclosingFrame--;
        }
        int framesInCommon = trace.length - 1 - lastFrame;
        for (int i = 0; i <= lastFrame; i++) {
            sb.append("\tat ").append(trace[i]).append("\n");
        }
        if (framesInCommon > 0) {
            sb.append("\t... ").append(framesInCommon).append(" more\n");
        }

        for (Throwable suppressed : throwable.getSuppressed()) {
            appendThrowable(sb, suppressed, "\tSuppressed: ", trace);
        }

        Throwable cause = throwable.getCause();
        if (cause != null) {
            return appendThrowable(sb, cause, "Caused by: ", trace);
        }
        return trace;
    }
    
    @Override
    public void printStackTrace() {
        System.err.println(getFullStackTrace());
    }
    
    @Override
    public void printStackTrace(java.io.PrintStream s) {
        s.println(getFullStackTrace());
    }
    
    @Override
    public void printStackTrace(java.io.PrintWriter s) {
        s.println(getFullStackTrace());
    }
}
