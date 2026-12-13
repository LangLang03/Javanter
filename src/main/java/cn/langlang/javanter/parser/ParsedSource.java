package cn.langlang.javanter.parser;

import cn.langlang.javanter.ast.misc.CompilationUnit;
import cn.langlang.javanter.ast.statement.Statement;
import java.util.List;

/** One parse product shared by lint and execution. Imports belong to the source header. */
public sealed interface ParsedSource {
    CompilationUnit unit();

    record Program(CompilationUnit unit) implements ParsedSource {}

    record Snippet(CompilationUnit unit, List<Statement> statements) implements ParsedSource {
        public Snippet {
            statements = List.copyOf(statements);
        }
    }
}
