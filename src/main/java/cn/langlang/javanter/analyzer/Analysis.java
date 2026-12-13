package cn.langlang.javanter.analyzer;

import java.util.List;

/** Immutable diagnostic snapshot for one analysis. */
public record Analysis(List<Diagnostic> errors, List<Diagnostic> warnings) {
    public Analysis {
        errors = List.copyOf(errors);
        warnings = List.copyOf(warnings);
    }

    public boolean hasErrors() { return !errors.isEmpty(); }
    public boolean hasWarnings() { return !warnings.isEmpty(); }
}
