package cn.langlang.javanter.api;

import cn.langlang.javanter.analyzer.Analysis;

/** Static errors found before linking types or evaluating any statements. */
public final class AnalysisException extends IllegalArgumentException {
    private final Analysis analysis;

    private AnalysisException(Analysis analysis) {
        super(analysis.errors().get(0).toString());
        this.analysis = analysis;
    }

    static void check(Analysis analysis) {
        if (analysis.hasErrors()) throw new AnalysisException(analysis);
    }

    public Analysis analysis() { return analysis; }
}
