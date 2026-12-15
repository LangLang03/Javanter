package cn.langlang.javanter.api;

import cn.langlang.javanter.analyzer.Analysis;
import cn.langlang.javanter.analyzer.StaticAnalyzer;
import cn.langlang.javanter.analyzer.StaticAnalyzer.File;
import cn.langlang.javanter.annotation.AbstractAnnotationProcessor;
import cn.langlang.javanter.annotation.DataAnnotationProcessor;
import cn.langlang.javanter.ast.misc.SourceTypes;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.parser.ParsedSource;
import cn.langlang.javanter.parser.Parser;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Owns types, static state and explicit host bindings for trusted scripts. Use a separate session
 * per independent caller. Statements have fresh locals. Parsing and execution errors propagate.
 */
public final class JavaSession {
    private final Interpreter engine = new Interpreter();

    /** Attach a debugger before running, or pass null to detach it. */
    public JavaSession debug(cn.langlang.javanter.debug.Debugger debugger) {
        engine.debug(debugger);
        return this;
    }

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

    public Analysis lint(Source source) { return lint(Collections.singletonList(source)); }

    /** All declarations are visible before any bodies are checked. No classes are published. */
    public Analysis lint(List<Source> sources) {
        return lint(sources, source -> source.parse(Parser::parseSource));
    }

    /** Validate and list main classes without linking or running any initializer. */
    public List<String> entryPoints(List<Source> sources) {
        var entries = new ArrayList<String>();
        AnalysisException.check(lint(sources, source -> {
            var unit = source.parse(Parser::parseCompilationUnit);
            var names = new SourceTypes(unit);
            for (var type : unit.getTypeDeclarations()) inspect(type,names.qualify(type.getName()),entries);
            return new ParsedSource.Program(unit);
        }));
        return entries;
    }

    private static void inspect(TypeDeclaration type, String name, List<String> entries) {
        List<MethodDeclaration> methods;
        if (type instanceof ClassDeclaration c) methods = c.getMethods();
        else if (type instanceof InterfaceDeclaration i) methods = i.getMethods();
        else if (type instanceof RecordDeclaration r) methods = r.getMethods();
        else if (type instanceof EnumDeclaration e) methods = e.getMethods();
        else return;
        for (var method : methods) {
            if (method.getName().equals("main") && java.lang.reflect.Modifier.isStatic(method.getModifiers())
                    && Program.mainParameters(method.getParameters())) {
                entries.add(name);
                break;
            }
        }
        for (var child : SourceTypes.nested(type)) inspect(child,name+"."+child.getName(),entries);
    }

    private Analysis lint(List<Source> sources, Function<Source, ParsedSource> parse) {
        var files = new ArrayList<File>();
        var reports = new ArrayList<Analysis>();
        for (var source : sources) {
            try {
                files.add(new File(source.name(), parse.apply(source)));
                reports.add(null);
            } catch (SyntaxException error) {
                reports.add(new Analysis(Collections.singletonList(error.diagnostic()), Collections.emptyList()));
            }
        }
        var checked = StaticAnalyzer.analyzeFiles(files, engine, Collections.singleton("args")).iterator();
        reports.replaceAll(report -> report == null ? checked.next() : report);
        return Analysis.combine(reports);
    }

    public Program load(String text) { return load(Source.of(text)); }

    public Program load(Source source) { return load(Collections.singletonList(source)); }

    /** Parse and validate the entire batch before linking the first declaration. */
    public Program load(List<Source> sources) {
        var files = sources.stream().map(source -> new File(source.name(),
                new ParsedSource.Program(source.parse(Parser::parseCompilationUnit)))).collect(Collectors.toList());
        return link(files);
    }

    private Program link(List<File> files) {
        AnalysisException.check(StaticAnalyzer.linkCalls(files,engine));
        var units = files.stream().map(file -> new Interpreter.Unit(file.name(), file.source().unit())).collect(Collectors.toList());
        return new Program(engine, engine.load(units));
    }

    public Program main(String className) { return new Program(engine, Collections.singletonList(type(className))); }

    /** Auto-detect a compilation unit or statements. A declarations-only unit loads without running. */
    public Object execute(String text) { return execute(Source.of(text)); }

    public Object execute(Source source, String... args) {
        var parsed = source.parse(Parser::parseSource);
        if (parsed instanceof ParsedSource.Program program) {
            Program loaded = link(Collections.singletonList(new File(source.name(), program)));
            return loaded.entryPoint().isPresent() ? loaded.run(args) : null;
        }
        return run(Prepared.snippet((ParsedSource.Snippet) parsed, source.name()), Collections.singletonMap("args", args.clone())).value();
    }

    /** Evaluate exactly one expression. Trailing tokens are rejected. */
    public Object eval(String expression) { return run(Prepared.expression(expression)); }

    public Execution snippet(String text) { return run(Prepared.snippet(text)); }

    public Execution snippet(String text, Map<String, ?> inputs) {
        return run(Prepared.snippet(text), inputs);
    }

    public <T> T run(Prepared<T> prepared) { return run(prepared, Collections.emptyMap()); }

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
