package cn.langlang.javanter.lexer;

import java.util.*;

/**
 * Scans Java string, character and text-block literals (including escape sequences)
 * and performs JLS 3.3 Unicode-escape preprocessing.
 *
 * <p>Extracted from {@code Lexer} so token dispatch and literal scanning stay
 * separately comprehensible.</p>
 */
final class StringLiteralScanner {
    private final Lexer lexer;

    StringLiteralScanner(Lexer lexer) {
        this.lexer = lexer;
    }

    /** Scans either a {@code "..."} string or a {@code """..."""} text block. */
    void scanStringLiteral() {
        if (lexer.peek() == '"' && lexer.peekNext() == '"') {
            lexer.advance();
            lexer.advance();
            scanTextBlock();
        } else {
            scanString();
        }
    }

    static String preprocessUnicodeEscapes(String input) {
        if (input.indexOf("\\u") < 0) {
            return input;
        }
        StringBuilder out = new StringBuilder(input.length());
        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);
            if (c != '\\') {
                out.append(c);
                i++;
                continue;
            }
            int runStart = i;
            while (i < input.length() && input.charAt(i) == '\\') {
                i++;
            }
            int backslashCount = i - runStart;
            for (int k = 0; k < backslashCount / 2; k++) {
                out.append('\\');
            }
            boolean odd = backslashCount % 2 == 1;
            if (odd && i < input.length() && input.charAt(i) == 'u') {
                int uEnd = i;
                while (uEnd < input.length() && input.charAt(uEnd) == 'u') {
                    uEnd++;
                }
                if (uEnd + 4 > input.length()) {
                    throw unicodeError(input, runStart);
                }
                int value = 0;
                for (int k = 0; k < 4; k++) {
                    int digit = Character.digit(input.charAt(uEnd + k), 16);
                    if (digit < 0) {
                        throw unicodeError(input, runStart);
                    }
                    value = value * 16 + digit;
                }
                out.append((char) value);
                i = uEnd + 4;
                continue;
            }
            if (odd) {
                out.append('\\');
            }
        }
        return out.toString();
    }

    private static Lexer.LexerException unicodeError(String input, int index) {
        int line = 1;
        for (int i = 0; i < index; i++) if (input.charAt(i) == '\n') line++;
        return new Lexer.LexerException("Invalid unicode escape sequence", line, index - input.lastIndexOf('\n', index));
    }

    void scanString() {
        StringBuilder value = new StringBuilder();
        while (lexer.peek() != '"' && !lexer.isAtEnd()) {
            if (lexer.peek() == '\n') {
                lexer.advance();
                lexer.line++;
                lexer.column = 1;
                value.append('\n');
                continue;
            }
            if (lexer.peek() == '\\') {
                lexer.advance();
                value.append(scanEscapeSequence());
            } else {
                value.append(lexer.advance());
            }
        }
        if (lexer.isAtEnd()) {
            throw lexer.error("Unterminated string");
        }
        lexer.advance();
        lexer.addToken(TokenType.STRING_LITERAL, value.toString());
    }
    
    void scanTextBlock() {
        StringBuilder value = new StringBuilder();
        
        if (lexer.peek() == '\n') {
            lexer.advance();
            lexer.line++;
            lexer.column = 1;
        }
        
        int minIndent = Integer.MAX_VALUE;
        List<String> lines = new ArrayList<>();
        StringBuilder currentLine = new StringBuilder();
        
        while (true) {
            if (lexer.isAtEnd()) {
                throw lexer.error("Unterminated text block");
            }
            
            char c = lexer.peek();
            
            if (c == '"' && lexer.peekNext() == '"' && peekNextNext() == '"') {
                // The closing delimiter line participates in the indentation
                // computation and is part of the content up to its indentation
                // (JLS 15.8.2), so it must not be dropped.
                String lineContent = currentLine.toString();
                int closingIndent = calculateIndent(lineContent);
                if (closingIndent < minIndent) {
                    minIndent = closingIndent;
                }
                lines.add(lineContent);
                break;
            }
            
            if (c == '\n') {
                String lineContent = currentLine.toString();
                int indent = calculateIndent(lineContent);
                if (!lineContent.trim().isEmpty() && indent < minIndent) {
                    minIndent = indent;
                }
                lines.add(lineContent);
                currentLine = new StringBuilder();
                lexer.advance();
                lexer.line++;
                lexer.column = 1;
            } else if (c == '\\') {
                lexer.advance();
                if (lexer.peek() == '\n') {
                    lexer.advance();
                    lexer.line++;
                    lexer.column = 1;
                    while (lexer.peek() == ' ' || lexer.peek() == '\t') {
                        lexer.advance();
                    }
                } else if (lexer.peek() == 's') {
                    lexer.advance();
                    currentLine.append(' ');
                } else if (lexer.peek() == '"') {
                    lexer.advance();
                    currentLine.append('"');
                } else if (lexer.peek() == '\'') {
                    lexer.advance();
                    currentLine.append('\'');
                } else if (lexer.peek() == '\\') {
                    lexer.advance();
                    currentLine.append('\\');
                } else {
                    currentLine.append(scanEscapeSequence());
                }
            } else {
                currentLine.append(lexer.advance());
            }
        }
        
        for (int i = 0; i < 3; i++) {
            lexer.advance();
        }
        
        if (minIndent == Integer.MAX_VALUE) {
            minIndent = 0;
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String lineContent = stripIndent(lines.get(i), minIndent);
            // Incidental trailing white space is removed from every line.
            int end = lineContent.length();
            while (end > 0 && (lineContent.charAt(end - 1) == ' '
                    || lineContent.charAt(end - 1) == '\t')) {
                end--;
            }
            result.append(lineContent, 0, end);
            if (i < lines.size() - 1) {
                result.append('\n');
            }
        }
        
        lexer.addToken(TokenType.STRING_LITERAL, result.toString());
    }
    
    int calculateIndent(String line) {
        int indent = 0;
        for (char c : line.toCharArray()) {
            if (c == ' ') indent++;
            else if (c == '\t') indent += 4;
            else break;
        }
        return indent;
    }
    
    String stripIndent(String line, int minIndent) {
        int removed = 0;
        StringBuilder result = new StringBuilder();
        for (char c : line.toCharArray()) {
            if ((c == ' ' || c == '\t') && removed < minIndent) {
                removed += (c == '\t' ? 4 : 1);
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }
    
    char peekNextNext() {
        if (lexer.current + 2 >= lexer.source.length()) return '\0';
        return lexer.source.charAt(lexer.current + 2);
    }
    
    void scanChar() {
        if (lexer.isAtEnd()) throw lexer.error("Unterminated character literal");
        char value;
        if (lexer.peek() == '\\') {
            lexer.advance();
            value = scanEscapeSequence();
        } else {
            value = lexer.advance();
        }
        if (lexer.peek() != '\'') {
            throw lexer.error("Unterminated character literal");
        }
        lexer.advance();
        lexer.addToken(TokenType.CHAR_LITERAL, value);
    }

    /**
     * Scans and returns the character value for an escape sequence.
     *
     * <p>Supported escape sequences:</p>
     * <ul>
     *   <li>{@code \b} - Backspace</li>
     *   <li>{@code \t} - Tab</li>
     *   <li>{@code \n} - Newline</li>
     *   <li>{@code \f} - Form feed</li>
     *   <li>{@code \r} - Carriage return</li>
     *   <li>{@code \"} - Double quote</li>
     *   <li>{@code \'} - Single quote</li>
     *   <li>{@code \\} - Backslash</li>
     *   <li>{@code \0-7} - Octal escape (1-3 digits)</li>
     *   <li>{@code \\uXXXX} - Unicode escape (4 hex digits)</li>
     * </ul>
     *
     * @return The interpreted character value
     * @throws LexerException if an invalid escape sequence is encountered
     */
    char scanEscapeSequence() {
        if (lexer.isAtEnd()) throw lexer.error("Unterminated escape sequence");
        char c = lexer.advance();
        switch (c) {
            case 'b': return '\b';
            case 's': return ' ';
            case 't': return '\t';
            case 'n': return '\n';
            case 'f': return '\f';
            case 'r': return '\r';
            case '"': return '"';
            case '\'': return '\'';
            case '\\': return '\\';
            case '0': case '1': case '2': case '3':
            case '4': case '5': case '6': case '7':
                return scanOctalEscape(c);
            case 'u':
                return scanUnicodeEscape();
            default:
                throw lexer.error("Invalid escape sequence: \\" + c);
        }
    }
    
    char scanOctalEscape(char first) {
        // JLS 3.10.1: \ OctalDigit | \ OctalDigit OctalDigit | \ ZeroToThree OctalDigit OctalDigit
        int value = first - '0';
        if (isOctalDigit(lexer.peek())) {
            value = value * 8 + (lexer.advance() - '0');
            if ((first == '0' || first == '1' || first == '2' || first == '3')
                    && isOctalDigit(lexer.peek())) {
                value = value * 8 + (lexer.advance() - '0');
            }
        }
        return (char) value;
    }
    
    char scanUnicodeEscape() {
        int value = 0;
        for (int i = 0; i < 4; i++) {
            char c = lexer.advance();
            if (!lexer.isHexDigit(c)) {
                throw lexer.error("Invalid unicode escape sequence");
            }
            value = value * 16 + lexer.hexValue(c);
        }
        return (char) value;
    }
    

    private boolean isOctalDigit(char c) {
        return c >= '0' && c <= '7';
    }
}
