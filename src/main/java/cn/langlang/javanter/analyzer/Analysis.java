package cn.langlang.javanter.analyzer;

import java.util.ArrayList;
import java.util.List;

/** Immutable diagnostic snapshot for one analysis. */
public record Analysis(List<Diagnostic> errors, List<Diagnostic> warnings) {
    public Analysis {
        errors = List.copyOf(errors);
        warnings = List.copyOf(warnings);
    }

    public static Analysis combine(List<Analysis> reports) {
        if (reports.size() == 1) return reports.get(0);
        var errors = new ArrayList<Diagnostic>();
        var warnings = new ArrayList<Diagnostic>();
        for (var report : reports) {
            errors.addAll(report.errors());
            warnings.addAll(report.warnings());
        }
        return new Analysis(errors, warnings);
    }

    public boolean hasErrors() { return !errors.isEmpty(); }
    public boolean hasWarnings() { return !warnings.isEmpty(); }
}
