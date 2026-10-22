package cn.langlang.javanter;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Architecture guards that keep the structural refactor from regressing.
 *
 * <p>These tests encode two rules that the code base previously violated:</p>
 * <ol>
 *   <li>no source file should grow back into a God Class (&gt; 800 lines);</li>
 *   <li>the front end (lexer/parser/AST) must not depend on the execution engine.</li>
 * </ol>
 */
public class ArchitectureGuardTest {

    private static final Path MAIN_SOURCES = Path.of("src/main/java");

    private static List<Path> mainSourceFiles() throws IOException {
        try (Stream<Path> stream = Files.walk(MAIN_SOURCES)) {
            return stream.filter(path -> path.toString().endsWith(".java")).toList();
        }
    }

    @Test
    public void noMainSourceFileExceedsEightHundredLines() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : mainSourceFiles()) {
            long lines = Files.readAllLines(file, StandardCharsets.UTF_8).size();
            if (lines > 800) {
                offenders.add(MAIN_SOURCES.relativize(file) + " (" + lines + " lines)");
            }
        }
        assertTrue(offenders.isEmpty(),
            "Files over 800 lines should be split into cohesive components: " + offenders);
    }

    @Test
    public void frontEndDoesNotDependOnExecutionEngine() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : mainSourceFiles()) {
            String relative = MAIN_SOURCES.relativize(file).toString().replace('\\', '/');
            if (!(relative.startsWith("cn/langlang/javanter/lexer/")
                    || relative.startsWith("cn/langlang/javanter/parser/")
                    || relative.startsWith("cn/langlang/javanter/ast/"))) {
                continue;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.startsWith("import cn.langlang.javanter.interpreter")
                        || trimmed.startsWith("import cn.langlang.javanter.runtime")) {
                    violations.add(relative + " -> " + trimmed);
                }
            }
        }
        assertTrue(violations.isEmpty(),
            "lexer/parser/ast must stay independent of the execution engine: " + violations);
    }

    @Test
    public void runtimeLayerDoesNotDependOnInterpreterOrParser() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : mainSourceFiles()) {
            String relative = MAIN_SOURCES.relativize(file).toString().replace('\\', '/');
            if (!relative.startsWith("cn/langlang/javanter/runtime/")) {
                continue;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.startsWith("import cn.langlang.javanter.interpreter")
                        || trimmed.startsWith("import cn.langlang.javanter.parser")) {
                    violations.add(relative + " -> " + trimmed);
                }
            }
        }
        assertTrue(violations.isEmpty(),
            "runtime must not depend on the interpreter or parser packages: " + violations);
    }

    @Test
    public void evaluatorDoesNotDependOnStatementExecutor() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : mainSourceFiles()) {
            String relative = MAIN_SOURCES.relativize(file).toString().replace('\\', '/');
            if (!relative.startsWith("cn/langlang/javanter/interpreter/evaluator/")) {
                continue;
            }
            try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
                lines.filter(line -> line.trim()
                                .startsWith("import cn.langlang.javanter.interpreter.executor"))
                        .forEach(line -> violations.add(relative + " -> " + line.trim()));
            }
        }
        assertTrue(violations.isEmpty(),
            "Expression evaluation must not depend on statement execution: " + violations);
    }
}
