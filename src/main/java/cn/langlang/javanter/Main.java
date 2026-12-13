package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.api.Program;
import cn.langlang.javanter.api.Source;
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
              --lint          Analyze each file without running it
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
        } catch (InterpreterException error) {
            err.println(error.getFullStackTrace());
        } catch (IOException | RuntimeException | AssertionError | LinkageError error) {
            err.println("Error: " + error.getMessage());
        } finally {
            caller.setContextClassLoader(previous);
        }
        return 1;
    }

    private static int execute(Options options, PrintStream out, PrintStream err) throws IOException {
        var session = new JavaSession().withDataAnnotations();
        Program entry = null;
        boolean failed = false;
        String[] args = options.arguments.toArray(String[]::new);
        for (Path file : options.files) {
            var source = Source.read(file);
            if (options.lint) {
                var report = session.lint(source);
                report.errors().forEach(err::println);
                report.warnings().forEach(out::println);
                failed |= report.hasErrors();
            } else if (options.files.size() == 1 && options.main == null) {
                session.execute(source, args);
                return 0;
            } else {
                Program program = session.load(source);
                if (entry == null && program.entryPoint().isPresent()) entry = program;
            }
        }
        if (options.lint) return failed ? 1 : 0;
        if (options.main != null) entry = session.main(options.main);
        if (entry == null) throw new IllegalArgumentException("No main method found");
        entry.run(args);
        return 0;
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
