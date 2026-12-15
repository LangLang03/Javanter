package cn.langlang.javanter.api;

import cn.langlang.javanter.analyzer.StaticAnalyzer;
import cn.langlang.javanter.ast.misc.CompilationUnit;
import cn.langlang.javanter.ast.statement.ExpressionStatement;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.parser.ParsedSource;
import cn.langlang.javanter.parser.Parser;
import cn.langlang.javanter.runtime.exception.ControlFlow;
import cn.langlang.javanter.runtime.exception.ReturnException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** Parsed once, bound to a session and fresh input variables only when run. */
public final class Prepared<T> {
    private final BiFunction<Interpreter, Map<String, ?>, T> operation;

    private Prepared(BiFunction<Interpreter, Map<String, ?>, T> operation) {
        this.operation = operation;
    }

    public static Prepared<Object> expression(String text) { return expression(Source.of(text)); }

    public static Prepared<Object> expression(Source source) {
        var expression = source.parse(Parser::parseExpression);
        var unit = new CompilationUnit(expression.getToken(), null, Collections.emptyList(), Collections.emptyList());
        var statement = new ExpressionStatement(expression.getToken(), expression);
        var file = new StaticAnalyzer.File(source.name(), new ParsedSource.Snippet(unit, Collections.singletonList(statement)));
        return new Prepared<>((engine, inputs) -> {
            AnalysisException.check(StaticAnalyzer.analyze(Collections.singletonList(file), engine, inputs.keySet()));
            var locals = engine.getGlobalEnv().push();
            inputs.forEach((name, value) -> Input.install(locals, name, value));
            return engine.inScope(locals, () -> engine.evaluateExpression(expression));
        });
    }

    public static Prepared<Execution> snippet(String text) { return snippet(Source.of(text)); }

    public static Prepared<Execution> snippet(Source source) {
        return snippet(source.parse(Parser::parseSnippet), source.name());
    }

    static Prepared<Execution> snippet(ParsedSource.Snippet snippet, String fileName) {
        var file = new StaticAnalyzer.File(fileName, snippet);
        return new Prepared<>((engine, inputs) -> {
            AnalysisException.check(StaticAnalyzer.analyze(Collections.singletonList(file), engine, inputs.keySet()));
            var locals = engine.imports(snippet.unit()).push();
            inputs.forEach((name, value) -> Input.install(locals, name, value));
            Object value = engine.snippet(fileName, locals, () -> {
                try {
                    snippet.statements().forEach(engine::executeStatement);
                    return null;
                } catch (ReturnException result) {
                    return result.getValue();
                } catch (ControlFlow invalid) {
                    throw new IllegalArgumentException(invalid.invalidTransfer());
                }
            });
            return new Execution(value, locals.getLocalVariables());
        });
    }

    T execute(Interpreter engine, Map<String, ?> inputs) { return operation.apply(engine, inputs); }
}
