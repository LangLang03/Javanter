package cn.langlang.javanter.analyzer;

/** Source coordinates are those of the original input, including for snippets. */
public record Diagnostic(Severity severity, int line, int column, String fileName,
                         String className, String methodName, String message) {
    public enum Severity { ERROR, WARNING }

    @Override
    public String toString() {
        String location = (fileName == null ? "" : fileName + ":") + line + ":" + column;
        String context = className == null ? "" : " (in " + className
                + (methodName == null ? "" : "." + methodName) + ")";
        String level = severity == Severity.ERROR ? "error" : "warning";
        return location + ": " + level + ": " + message + context;
    }
}
