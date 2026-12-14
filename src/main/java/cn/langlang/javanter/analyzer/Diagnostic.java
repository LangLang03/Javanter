package cn.langlang.javanter.analyzer;

/** Source coordinates are those of the original input, including for snippets. */
public record Diagnostic(Severity severity, int line, int column, String fileName,
                         String className, String methodName, String message, Code code) {
    public enum Severity { ERROR, WARNING }

    /** Stable identifiers for tools. The message is intended for people. */
    public enum Code {
        LEXICAL("LEX001"), SYNTAX("SYN001"),
        UNKNOWN_SYMBOL("SYM001"), UNKNOWN_TYPE("SYM002"), UNKNOWN_METHOD("SYM003"),
        UNKNOWN_FIELD("SYM004"), DUPLICATE_TYPE("SYM005"), CYCLIC_INHERITANCE("SYM006"),
        INCOMPATIBLE_TYPE("TYP001"), ARGUMENT_COUNT("TYP002"), MISSING_INITIALIZER("TYP003"),
        INVALID_TARGET("TYP004"), STATIC_CONTEXT("ACC001"), CONSTRUCTOR_POSITION("ACC002"),
        UNKNOWN_IMPORT("IMP001"), CONFLICTING_IMPORT("IMP002"),
        MISSING_PERMITS("WRN001"), INVALID_MODIFIERS("WRN002"), MISSING_BODY("WRN003"),
        OTHER("GEN001");

        private final String id;
        Code(String id) { this.id = id; }
        public String id() { return id; }
    }

    public Diagnostic(Severity severity, int line, int column, String fileName,
                      String className, String methodName, String message) {
        this(severity, line, column, fileName, className, methodName, message, Code.OTHER);
    }

    @Override
    public String toString() {
        String location = (fileName == null ? "" : fileName + ":") + line + ":" + column;
        String context = className == null ? "" : " (in " + className
                + (methodName == null ? "" : "." + methodName) + ")";
        String level = severity == Severity.ERROR ? "error" : "warning";
        return location + ": " + level + " [" + code.id() + "]: " + message + context;
    }
}
