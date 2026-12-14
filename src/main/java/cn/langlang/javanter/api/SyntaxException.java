package cn.langlang.javanter.api;

import cn.langlang.javanter.analyzer.Diagnostic;

/** An error encountered before any statements in this source have run. */
public final class SyntaxException extends IllegalArgumentException {
    private final Diagnostic diagnostic;

    SyntaxException(String file, int line, int column, String message, Diagnostic.Code code, Throwable cause) {
        this(new Diagnostic(Diagnostic.Severity.ERROR, line, column, file, null, null, message, code), cause);
    }

    private SyntaxException(Diagnostic diagnostic, Throwable cause) {
        super(diagnostic.toString(), cause);
        this.diagnostic = diagnostic;
    }

    public Diagnostic diagnostic() { return diagnostic; }
}
