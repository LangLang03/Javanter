package cn.langlang.javanter.api;

import cn.langlang.javanter.analyzer.Analysis;
import cn.langlang.javanter.analyzer.StaticAnalyzer;
import cn.langlang.javanter.analyzer.StaticAnalyzer.File;
import cn.langlang.javanter.annotation.AbstractAnnotationProcessor;
import cn.langlang.javanter.annotation.DataAnnotationProcessor;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.parser.ParsedSource;
import cn.langlang.javanter.parser.Parser;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;
import java.util.function.Function;

/**
 * Owns types, static state and explicit host bindings for trusted scripts. Use a separate session
 * per independent caller. Statements have fresh locals. Parsing and execution errors propagate.
 */
public final class JavaSession {
    private final Interpreter engine = new Interpreter();

    public JavaSession bind(String name, Object value) {
        engine.getGlobalEnv().defineVariable(Objects.requireNonNull(name), value);
        return this;
    }

    public JavaSession function(String name, Function<List<Object>, Object> body) {
        Objects.requireNonNull(body);
        return bind(name, (Callable) (context, target, arguments) -> body.apply(Collections.unmodifiableList(arguments)));
    }

    public Object binding(String name) {
        if (!engine.getGlobalEnv().hasVariable(name)) throw new IllegalArgumentException("Unknown binding: " + name);
        return engine.getGlobalEnv().getVariable(name);
    }

    public JavaSession processor(AbstractAnnotationProcessor processor) {
        engine.addAnnotationProcessor(processor);
        return this;
    }

    public JavaSession withDataAnnotations() { return processor(new DataAnnotationProcessor()); }

    public Analysis lint(String text) { return lint(Source.of(text)); }

    public Analysis lint(Source source) { return lint(List.of(source)); }

    /** All declarations are visible before any bodies are checked. No classes are published. */
    public Analysis lint(List<Source> sources) {
        var files = new ArrayList<File>();
        var reports = new ArrayList<Analysis>();
        for (var source : sources) {
            try {
                files.add(new File(source.name(), source.parse(Parser::parseSource)));
                reports.add(null);
            } catch (SyntaxException error) {
                reports.add(new Analysis(List.of(error.diagnostic()), List.of()));
            }
        }
        var checked = StaticAnalyzer.analyzeFiles(files, engine, Set.of("args")).iterator();
        reports.replaceAll(report -> report == null ? checked.next() : report);
        return Analysis.combine(reports);
    }

    public Program load(String text) { return load(Source.of(text)); }

    public Program load(Source source) { return load(List.of(source)); }

    /** Parse and validate the entire batch before linking the first declaration. */
    public Program load(List<Source> sources) {
        var files = sources.stream().map(source -> new File(source.name(),
                new ParsedSource.Program(source.parse(Parser::parseCompilationUnit)))).toList();
        return link(files);
    }

    private Program link(List<File> files) {
        AnalysisException.check(StaticAnalyzer.analyze(files, engine, Set.of()));
        var units = files.stream().map(file -> new Interpreter.Unit(file.name(), file.source().unit())).toList();
        return new Program(engine, engine.load(units));
    }

    public Program main(String className) { return new Program(engine, List.of(type(className))); }

    /** Auto-detect a compilation unit or statements. A declarations-only unit loads without running. */
    public Object execute(String text) { return execute(Source.of(text)); }

    public Object execute(Source source, String... args) {
        var parsed = source.parse(Parser::parseSource);
        if (parsed instanceof ParsedSource.Program program) {
            Program loaded = link(List.of(new File(source.name(), program)));
            return loaded.entryPoint().isPresent() ? loaded.run(args) : null;
        }
        return run(Prepared.snippet((ParsedSource.Snippet) parsed, source.name()), Map.of("args", args.clone())).value();
    }

    /** Evaluate exactly one expression. Trailing tokens are rejected. */
    public Object eval(String expression) { return run(Prepared.expression(expression)); }

    public Execution snippet(String text) { return run(Prepared.snippet(text)); }

    public Execution snippet(String text, Map<String, ?> inputs) {
        return run(Prepared.snippet(text), inputs);
    }

    public <T> T run(Prepared<T> prepared) { return run(prepared, Map.of()); }

    public <T> T run(Prepared<T> prepared, Map<String, ?> inputs) {
        return prepared.execute(engine, inputs);
    }

    public ScriptClass registerClass(String name) { return engine.getGlobalEnv().registerClass(name); }

    public ScriptClass type(String name) {
        ScriptClass type = engine.getGlobalEnv().getClass(name);
        if (type == null) throw new IllegalArgumentException("Class not found: " + name);
        return type;
    }

    public RuntimeObject construct(String name, Object... args) {
        return engine.instantiate(type(name), Arrays.asList(args));
    }

    public Object callStatic(String className, String methodName, Object... args) {
        var owner = type(className);
        var arguments = Arrays.asList(args);
        var method = owner.getMethod(methodName, arguments);
        if (method == null || !method.isStatic()) {
            throw new IllegalArgumentException("Static method not found: " + className + "." + methodName);
        }
        engine.initializeClass(owner);
        return engine.invokeMethod(null, method, arguments);
    }
}
