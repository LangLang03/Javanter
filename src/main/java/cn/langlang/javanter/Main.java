package cn.langlang.javanter;

import cn.langlang.javanter.analyzer.Analysis;
import cn.langlang.javanter.analyzer.Diagnostic;
import cn.langlang.javanter.api.AnalysisException;
import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.api.Program;
import cn.langlang.javanter.api.Source;
import cn.langlang.javanter.api.SyntaxException;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import java.io.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** CLI adapter. Only the process entry point terminates the JVM. */
public final class Main {
    private static final String HELP = """
            Usage: javanter [options] FILE.java... [-- ARG...]
              --main CLASS    Select an entry point by class name
              --lint          Analyze all files together without running them
              --class-path P  Add directories or JARs to the host class path
              --help          Show this help
              --version       Show version""";

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 0) {
            out.println(HELP);
            return 0;
        }
        Options options = new Options();
        try {
            options.parse(args);
        } catch (IllegalArgumentException error) {
            err.println(error.getMessage());
            err.println(HELP);
            return 2;
        }
        if (options.help || options.version) {
            String version = Main.class.getPackage().getImplementationVersion();
            out.println(options.help ? HELP : "Javanter " + Objects.requireNonNullElse(version, "dev"));
            return 0;
        }
        Thread caller = Thread.currentThread();
        ClassLoader previous = caller.getContextClassLoader();
        try (var loader = options.loader(previous)) {
            if (loader != null) caller.setContextClassLoader(loader);
            return execute(options, out, err);
        } catch (IOException error) {
            err.println("I/O error [IO001]: " + error.getMessage());
        } catch (RuntimeException | AssertionError | LinkageError error) {
            var reason = error instanceof InterpreterException && error.getCause() != null ? error.getCause() : error;
            var frames = error instanceof InterpreterException failure ? failure.getInterpreterStackTrace() : List.of();
            if (frames.isEmpty() && options.files.size() == 1) err.print(options.files.get(0) + ": ");
            String detail = reason.getMessage() == null ? "" : ": " + reason.getMessage();
            err.println("Runtime error [RUN001]: " + reason.getClass().getSimpleName() + detail);
            frames.forEach(err::println);
        } finally {
            caller.setContextClassLoader(previous);
        }
        return 1;
    }

    private static int execute(Options options, PrintStream out, PrintStream err) throws IOException {
        var session = new JavaSession().withDataAnnotations();
        var sources = new ArrayList<Source>();
        for (Path file : options.files) sources.add(Source.read(file));
        String[] args = options.arguments.toArray(String[]::new);
        try {
            if (options.lint) return report(session.lint(sources), sources, out, err);
            if (sources.size() == 1 && options.main == null) {
                session.execute(sources.get(0), args);
                return 0;
            }
            Program entry = session.load(sources);
            if (options.main != null) {
                try {
                    entry = session.main(options.main);
                } catch (IllegalArgumentException missing) {
                    err.println("Entry error [ENT001]: " + missing.getMessage());
                    return 1;
                }
            }
            if (entry.entryPoint().isEmpty()) {
                err.println("Entry error [ENT002]: No static main(String[]) entry point");
                return 1;
            }
            entry.run(args);
            return 0;
        } catch (SyntaxException failure) {
            return report(new Analysis(List.of(failure.diagnostic()), List.of()), sources, out, err);
        } catch (AnalysisException failure) {
            return report(failure.analysis(), sources, out, err);
        }
    }

    private static int report(Analysis analysis, List<Source> sources, PrintStream out, PrintStream err) {
        if (!analysis.hasErrors() && !analysis.hasWarnings()) return 0;
        var lines = new HashMap<String, List<String>>();
        for (var source : sources) lines.put(source.name(), source.text().lines().toList());
        for (var diagnostic : analysis.errors()) printDiagnostic(diagnostic, lines, err);
        for (var diagnostic : analysis.warnings()) printDiagnostic(diagnostic, lines, out);
        (analysis.hasErrors() ? err : out).printf("%d error(s), %d warning(s)%n",
                analysis.errors().size(), analysis.warnings().size());
        return analysis.hasErrors() ? 1 : 0;
    }

    private static void printDiagnostic(Diagnostic diagnostic, Map<String, List<String>> lines, PrintStream stream) {
        stream.println(diagnostic);
        var source = lines.get(diagnostic.fileName());
        int index = diagnostic.line() - 1;
        if (source == null || index < 0 || index >= source.size()) return;
        String line = source.get(index);
        int column = Math.min(line.length(), Math.max(0, diagnostic.column() - 1));
        stream.println("    " + line);
        stream.println("    " + line.substring(0, column).replaceAll("[^\\t]", " ") + "^");
    }

    private static final class Options {
        final List<Path> files = new ArrayList<>();
        final List<Path> classpath = new ArrayList<>();
        final List<String> arguments = new ArrayList<>();
        String main;
        boolean lint;
        boolean help;
        boolean version;

        void parse(String[] args) {
            var tokens = new ArrayDeque<>(Arrays.asList(args));
            while (!tokens.isEmpty()) {
                String option = tokens.remove();
                switch (option) {
                    case "-h", "--help" -> { help = true; return; }
                    case "-v", "--version" -> { version = true; return; }
                    case "--lint", "-lint" -> lint = true;
                    case "--main", "-main" -> main = value(tokens, option);
                    case "-exec" -> files.add(Path.of(value(tokens, option)));
                    case "-cp", "--class-path" -> {
                        for (String item : value(tokens, option).split(File.pathSeparator)) {
                            if (!item.isEmpty()) classpath.add(Path.of(item));
                        }
                    }
                    case "--" -> { arguments.addAll(tokens); tokens.clear(); }
                    default -> {
                        if (option.startsWith("-")) throw new IllegalArgumentException("Unknown option: " + option);
                        files.add(Path.of(option));
                    }
                }
            }
            if (files.isEmpty()) throw new IllegalArgumentException("Missing source file");
        }

        private String value(Deque<String> tokens, String option) {
            if (tokens.isEmpty()) throw new IllegalArgumentException("Missing value for " + option);
            return tokens.remove();
        }

        URLClassLoader loader(ClassLoader parent) throws IOException {
            if (classpath.isEmpty()) return null;
            List<URL> urls = new ArrayList<>();
            for (Path path : classpath) {
                if (!Files.exists(path)) throw new FileNotFoundException("Classpath entry not found: " + path);
                urls.add(path.toUri().toURL());
            }
            return new URLClassLoader(urls.toArray(URL[]::new), parent == null ? ClassLoader.getSystemClassLoader() : parent);
        }
    }
}
