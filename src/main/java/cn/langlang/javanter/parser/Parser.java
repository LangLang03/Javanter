package cn.langlang.javanter.parser;

import cn.langlang.javanter.lexer.*;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.statement.Statement;
import java.util.*;

public class Parser {
    private final TokenReader reader;
    private final ModifierAndAnnotationParser modifierAndAnnotationParser;
    private final TypeParser typeParser;
    private final ExpressionParser expressionParser;
    private final StatementParser statementParser;
    private final DeclarationParser declarationParser;
    private final CaseLabelParser caseLabelParser;

    public Parser(List<Token> tokens) {
        this.reader = new TokenReader(tokens);
        this.modifierAndAnnotationParser = new ModifierAndAnnotationParser(reader);
        this.typeParser = new TypeParser(reader, modifierAndAnnotationParser);
        this.expressionParser = new ExpressionParser(reader, modifierAndAnnotationParser, typeParser);
        this.declarationParser = new DeclarationParser(reader, modifierAndAnnotationParser, typeParser);
        this.statementParser = new StatementParser(reader, modifierAndAnnotationParser, typeParser, declarationParser);
        this.caseLabelParser = new CaseLabelParser(reader, typeParser);

        this.expressionParser.setStatementParser(statementParser);
        this.expressionParser.setDeclarationParser(declarationParser);
        this.statementParser.setExpressionParser(expressionParser);
        this.declarationParser.setExpressionParser(expressionParser);
        this.declarationParser.setStatementParser(statementParser);
        this.modifierAndAnnotationParser.setExpressionParser(expressionParser);
        this.modifierAndAnnotationParser.setTypeParser(typeParser);
        this.caseLabelParser.setExpressionParser(expressionParser);
        this.statementParser.setCaseLabelParser(caseLabelParser);
        this.expressionParser.setCaseLabelParser(caseLabelParser);
    }

    public static Parser of(String text) {
        return new Parser(new Lexer(Objects.requireNonNull(text, "text")).scanTokens());
    }

    public Expression parseExpression() {
        Expression expression = expressionParser.parseExpression();
        if (!reader.isAtEnd()) throw new ParseError(reader.peek(), "Unexpected token after expression");
        return expression;
    }

    public CompilationUnit parseCompilationUnit() {
        return parseProgram(header());
    }

    public ParsedSource parseSource(BlockCache previous, BlockCache next) {
        statementParser.previous = previous;
        statementParser.next = next;
        return parseSource();
    }

    public ParsedSource parseSource() {
        CompilationUnit header = header();
        if (header.getPackageDeclaration() != null || startsType()) {
            return new ParsedSource.Program(parseProgram(header));
        }
        return statements(header);
    }

    public ParsedSource.Snippet parseSnippet() {
        CompilationUnit header = header();
        if (header.getPackageDeclaration() != null) {
            throw new ParseError(header.getPackageDeclaration().getToken(), "Unexpected package in snippet");
        }
        return statements(header);
    }

    private ParsedSource.Snippet statements(CompilationUnit header) {
        List<Statement> statements = new ArrayList<>();
        while (!reader.isAtEnd()) statements.add(statementParser.parseStatement());
        return new ParsedSource.Snippet(header, statements);
    }

    // Only the first declaration matters. Foo.class inside an expression is a literal.
    private boolean startsType() {
        int start = reader.getCurrentPosition();
        modifierAndAnnotationParser.parseModifiers();
        boolean declaration = switch (reader.peek().getType()) {
            case CLASS, INTERFACE, ENUM, RECORD, AT -> true;
            default -> false;
        };
        reader.setCurrentPosition(start);
        return declaration;
    }

    private CompilationUnit header() {
        Token token = reader.peek();
        PackageDeclaration pkg = reader.match(TokenType.PACKAGE) ? parsePackageDeclaration() : null;
        List<ImportDeclaration> imports = new ArrayList<>();
        while (reader.match(TokenType.IMPORT)) imports.add(parseImportDeclaration());
        return new CompilationUnit(token, pkg, imports, Collections.emptyList());
    }

    private CompilationUnit parseProgram(CompilationUnit header) {
        List<TypeDeclaration> types = new ArrayList<>();
        while (!reader.isAtEnd()) types.add(declarationParser.parseTypeDeclaration());
        return new CompilationUnit(header.getToken(), header.getPackageDeclaration(), header.getImports(), types);
    }

    private PackageDeclaration parsePackageDeclaration() {
        Token token = reader.previous();
        String name = parseQualifiedName();
        reader.consume(TokenType.SEMICOLON, "Expected ';' after package declaration");
        var declaration = new PackageDeclaration(token, name);
        if (token.getJavadoc() != null) declaration.setJavadoc(token.getJavadoc());
        return declaration;
    }

    private ImportDeclaration parseImportDeclaration() {
        Token token = reader.previous();
        boolean isStatic = reader.match(TokenType.STATIC);
        String name = parseQualifiedName();
        boolean isAsterisk = false;

        if (reader.check(TokenType.DOT) && reader.checkNext(TokenType.STAR)) {
            reader.advance();
            reader.advance();
            isAsterisk = true;
        }

        reader.consume(TokenType.SEMICOLON, "Expected ';' after import declaration");
        return new ImportDeclaration(token, name, isStatic, isAsterisk);
    }

    private String parseQualifiedName() {
        StringBuilder sb = new StringBuilder();
        sb.append(reader.consume(TokenType.IDENTIFIER, "Expected identifier").getLexeme());

        while (reader.check(TokenType.DOT) && reader.checkNext(TokenType.IDENTIFIER)) {
            reader.match(TokenType.DOT);
            sb.append(".");
            sb.append(reader.advance().getLexeme());
        }

        return sb.toString();
    }

    public static class ParseError extends RuntimeException {
        private final Token token;
        private final String detail;

        public ParseError(Token token, String message) {
            super(message + " at line " + token.getLine());
            this.token = token;
            this.detail = message;
        }

        public String detail() { return detail; }
        public Token getToken() { return token; }
    }
}
