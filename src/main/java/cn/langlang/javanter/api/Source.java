package cn.langlang.javanter.api;

import cn.langlang.javanter.lexer.Lexer;
import cn.langlang.javanter.parser.Parser;
import java.util.function.Function;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** Java source with a display name for diagnostics and stack frames. */
public record Source(String name, String text) {
    public Source {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(text, "text");
    }

    public static Source of(String text) { return new Source("<input>", text); }

    public static Source read(Path path) throws IOException {
        return new Source(path.toString(), Files.readString(path));
    }

    <T> T parse(Function<Parser, T> operation) {
        try {
            return operation.apply(Parser.of(text));
        } catch (Parser.ParseError error) {
            var token = error.getToken();
            throw new SyntaxException(name, token.getLine(), token.getColumn(), error.detail(), error);
        } catch (Lexer.LexerException error) {
            throw new SyntaxException(name, error.line(), error.column(), error.getMessage(), error);
        }
    }
}
