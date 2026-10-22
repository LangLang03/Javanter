package cn.langlang.javanter.parser;

import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.type.*;
import java.util.*;

public class StatementParser {
    private final TokenReader reader;
    private final ModifierAndAnnotationParser modifierAndAnnotationParser;
    private final TypeParser typeParser;
    private final TypeDeclarationParser typeDeclarationParser;
    private ExpressionParser expressionParser;
    
    public StatementParser(TokenReader reader, ModifierAndAnnotationParser modifierAndAnnotationParser, TypeParser typeParser) {
        this.reader = reader;
        this.modifierAndAnnotationParser = modifierAndAnnotationParser;
        this.typeParser = typeParser;
        this.typeDeclarationParser = new TypeDeclarationParser(reader, modifierAndAnnotationParser, typeParser);
        this.typeDeclarationParser.setStatementParser(this);
    }
    
    public void setExpressionParser(ExpressionParser expressionParser) {
        this.expressionParser = expressionParser;
        this.typeDeclarationParser.setExpressionParser(expressionParser);
    }

    /** Wires the parser used for statement bodies inside type declarations. */
    void setTypeDeclarationStatementParser() {
        this.typeDeclarationParser.setStatementParser(this);
    }

    private TypeDeclaration parseTypeDeclaration() {
        return typeDeclarationParser.parseTypeDeclaration();
    }
    
    public BlockStatement parseBlock() {
        Token token = reader.previous();
        List<Statement> statements = new ArrayList<>();
        
        while (!reader.check(TokenType.RBRACE) && !reader.check(TokenType.EOF)) {
            statements.add(parseStatement());
        }
        
        reader.consume(TokenType.RBRACE, "Expected '}' after block");
        return new BlockStatement(token, statements);
    }
    
    public Statement parseStatement() {
        if (reader.match(TokenType.LBRACE)) {
            return parseBlock();
        }
        
        if (reader.match(TokenType.IF)) {
            return parseIfStatement();
        }
        
        if (reader.match(TokenType.WHILE)) {
            return parseWhileStatement();
        }
        
        if (reader.match(TokenType.DO)) {
            return parseDoStatement();
        }
        
        if (reader.match(TokenType.FOR)) {
            return parseForStatement();
        }
        
        if (reader.match(TokenType.SWITCH)) {
            return parseSwitchStatement();
        }
        
        if (reader.match(TokenType.YIELD)) {
            return parseYieldStatement();
        }
        
        if (reader.match(TokenType.RETURN)) {
            return parseReturnStatement();
        }
        
        if (reader.match(TokenType.THROW)) {
            return parseThrowStatement();
        }
        
        if (reader.match(TokenType.TRY)) {
            return parseTryStatement();
        }
        
        if (reader.match(TokenType.SYNCHRONIZED)) {
            return parseSynchronizedStatement();
        }
        
        if (reader.match(TokenType.ASSERT)) {
            return parseAssertStatement();
        }
        
        if (reader.match(TokenType.BREAK)) {
            return parseBreakStatement();
        }
        
        if (reader.match(TokenType.CONTINUE)) {
            return parseContinueStatement();
        }
        
        if (reader.match(TokenType.SEMICOLON)) {
            return new EmptyStatement(reader.previous());
        }
        
        if (reader.match(TokenType.THIS)) {
            if (reader.match(TokenType.LPAREN)) {
                List<Expression> args = new ArrayList<>();
                if (!reader.check(TokenType.RPAREN)) {
                    args = expressionParser.parseArgumentList();
                }
                reader.consume(TokenType.RPAREN, "Expected ')' after this call");
                reader.consume(TokenType.SEMICOLON, "Expected ';' after this call");
                return new ExpressionStatement(reader.previous(), 
                    new MethodInvocationExpression(reader.previous(), new ThisExpression(reader.previous(), null), 
                        new ArrayList<>(), "this", args));
            } else {
                return parseExpressionStatementWithPrefix(new ThisExpression(reader.previous(), null));
            }
        }

        if (reader.match(TokenType.SUPER)) {
            if (reader.match(TokenType.LPAREN)) {
                Token token = reader.previous();
                List<Expression> args = new ArrayList<>();
                if (!reader.check(TokenType.RPAREN)) {
                    args = expressionParser.parseArgumentList();
                }
                reader.consume(TokenType.RPAREN, "Expected ')' after super call");
                reader.consume(TokenType.SEMICOLON, "Expected ';' after super call");
                return new ExpressionStatement(token,
                    new MethodInvocationExpression(token, new SuperExpression(token, null),
                        new ArrayList<>(), "super", args));
            } else {
                return parseExpressionStatementWithPrefix(new SuperExpression(reader.previous(), null));
            }
        }
        
        if (checkIdentifier()) {
            if (reader.checkNext(TokenType.COLON)) {
                return parseLabelStatement();
            }
            
            if (isLocalVariableDeclaration()) {
                return parseLocalVariableDeclaration();
            }
        }
        
        if (reader.check(TokenType.AT) && isLocalVariableDeclaration()) {
            return parseLocalVariableDeclaration();
        }
        
        if (isLocalTypeDeclaration()) {
            TypeDeclaration typeDecl = parseTypeDeclaration();
            return new LocalClassDeclarationStatement(typeDecl.getToken(), typeDecl);
        }
        
        if (isLocalVariableDeclaration()) {
            return parseLocalVariableDeclaration();
        }
        
        return parseExpressionStatement();
    }
    
    private boolean isLocalTypeDeclaration() {
        int save = reader.getCurrentPosition();
        try {
            modifierAndAnnotationParser.parseAnnotations();
            modifierAndAnnotationParser.parseModifiers();
            
            if (reader.check(TokenType.CLASS) || reader.check(TokenType.INTERFACE) || 
                reader.check(TokenType.ENUM) || reader.check(TokenType.RECORD) ||
                reader.check(TokenType.AT) || reader.check(TokenType.SEALED) ||
                reader.check(TokenType.NON_SEALED)) {
                return true;
            }
            
            return false;
        } finally {
            reader.setCurrentPosition(save);
        }
    }
    
    public ExpressionStatement parseExpressionStatementWithPrefix(Expression prefix) {
        Expression expression = expressionParser.parsePostfixExpressionWithPrefix(prefix);
        expression = expressionParser.parseBinaryExpressionRest(expression, 0);
        expression = expressionParser.parseTernaryExpressionRest(expression);
        
        if (expressionParser.isAssignmentOperator(reader.peek().getType())) {
            Token token = reader.advance();
            Expression value = expressionParser.parseAssignmentExpression();
            expression = new AssignmentExpression(token, expression, token.getType(), value);
        }
        
        reader.consume(TokenType.SEMICOLON, "Expected ';' after expression");
        return new ExpressionStatement(expression.getToken(), expression);
    }
    
    public boolean isLocalVariableDeclaration() {
        int save = reader.getCurrentPosition();
        try {
            modifierAndAnnotationParser.parseAnnotations();
            modifierAndAnnotationParser.parseModifiers();
            
            if (reader.check(TokenType.CLASS) || reader.check(TokenType.INTERFACE) || 
                reader.check(TokenType.ENUM) || reader.check(TokenType.RECORD) ||
                reader.check(TokenType.SEALED) || reader.check(TokenType.NON_SEALED)) {
                return false;
            }
            
            if (reader.check(TokenType.INT) || reader.check(TokenType.LONG) || reader.check(TokenType.SHORT) ||
                reader.check(TokenType.BYTE) || reader.check(TokenType.CHAR) || reader.check(TokenType.BOOLEAN) ||
                reader.check(TokenType.FLOAT) || reader.check(TokenType.DOUBLE)) {
                return true;
            }
            
            if (reader.check(TokenType.VAR)) {
                return true;
            }
            
            if (reader.check(TokenType.IDENTIFIER)) {
                reader.advance();
                while (reader.match(TokenType.DOT)) {
                    if (!reader.match(TokenType.IDENTIFIER)) return false;
                }
                
                if (reader.match(TokenType.LT)) {
                    int depth = 1;
                    while (depth > 0 && !reader.check(TokenType.EOF)) {
                        int closed = consumeClosingAngleBrackets();
                        if (closed > 0) {
                            depth -= closed;
                        } else if (reader.match(TokenType.LT)) {
                            depth++;
                        } else {
                            reader.advance();
                        }
                    }
                }
                
                while (true) {
                    modifierAndAnnotationParser.parseAnnotations();
                    if (reader.match(TokenType.LBRACKET)) {
                        modifierAndAnnotationParser.parseAnnotations();
                        if (!reader.match(TokenType.RBRACKET)) return false;
                    } else {
                        break;
                    }
                }
                
                return reader.check(TokenType.IDENTIFIER)
                        || isContextualIdentifier(reader.peek().getType());
            }
            
            return false;
        } finally {
            reader.setCurrentPosition(save);
        }
    }
    
    private int consumeClosingAngleBrackets() {
        TokenType type = reader.peek().getType();
        if (type == TokenType.GT) {
            reader.advance();
            return 1;
        } else if (type == TokenType.RSHIFT) {
            reader.advance();
            return 2;
        } else if (type == TokenType.URSHIFT) {
            reader.advance();
            return 3;
        }
        return 0;
    }
    
    public boolean isForEachLoop() {
        int save = reader.getCurrentPosition();
        try {
            modifierAndAnnotationParser.parseAnnotations();
            modifierAndAnnotationParser.parseModifiers();
            
            if (reader.check(TokenType.INT) || reader.check(TokenType.LONG) || reader.check(TokenType.SHORT) ||
                reader.check(TokenType.BYTE) || reader.check(TokenType.CHAR) || reader.check(TokenType.BOOLEAN) ||
                reader.check(TokenType.FLOAT) || reader.check(TokenType.DOUBLE)) {
                reader.advance();
                while (reader.match(TokenType.LBRACKET)) {
                    if (!reader.match(TokenType.RBRACKET)) return false;
                }
                if (reader.check(TokenType.IDENTIFIER) && reader.checkNext(TokenType.COLON)) {
                    return true;
                }
                return false;
            }
            
            if (reader.check(TokenType.VAR)) {
                reader.advance();
                if (reader.check(TokenType.IDENTIFIER) && reader.checkNext(TokenType.COLON)) {
                    return true;
                }
                return false;
            }
            
            if (reader.check(TokenType.IDENTIFIER)) {
                reader.advance();
                while (reader.check(TokenType.DOT) && reader.checkNext(TokenType.IDENTIFIER)) {
                    reader.match(TokenType.DOT);
                    reader.advance();
                }
                
                if (reader.match(TokenType.LT)) {
                    int depth = 1;
                    while (depth > 0 && !reader.check(TokenType.EOF)) {
                        int closed = consumeClosingAngleBrackets();
                        if (closed > 0) {
                            depth -= closed;
                        } else if (reader.match(TokenType.LT)) {
                            depth++;
                        } else {
                            reader.advance();
                        }
                    }
                }
                
                while (reader.match(TokenType.LBRACKET)) {
                    if (!reader.match(TokenType.RBRACKET)) return false;
                }
                
                if (reader.check(TokenType.IDENTIFIER) && reader.checkNext(TokenType.COLON)) {
                    return true;
                }
            }
            
            return false;
        } finally {
            reader.setCurrentPosition(save);
        }
    }
    
    public LocalVariableDeclaration parseLocalVariableDeclaration() {
        Token token = reader.peek();
        List<Annotation> annotations = modifierAndAnnotationParser.parseAnnotations();
        int modifiers = modifierAndAnnotationParser.parseModifiers();
        
        Type type;
        boolean isVar = false;
        if (reader.match(TokenType.VAR)) {
            isVar = true;
            type = new Type(reader.previous(), "var", new ArrayList<>(), 0, new ArrayList<>());
        } else {
            type = typeParser.parseType();
        }
        
        List<LocalVariableDeclaration.VariableDeclarator> declarators = new ArrayList<>();
        
        do {
            String name = expressionParser.consumeIdentifier("Expected variable name");
            
            int arrayDims = 0;
            while (reader.match(TokenType.LBRACKET)) {
                reader.consume(TokenType.RBRACKET, "Expected ']' after '['");
                arrayDims++;
            }
            
            Expression initializer = null;
            if (isVar) {
                reader.consume(TokenType.ASSIGN, "var must be initialized");
                if (reader.match(TokenType.LBRACE)) {
                    initializer = expressionParser.parseArrayInitializer();
                } else {
                    initializer = expressionParser.parseExpression();
                }
            } else if (reader.match(TokenType.ASSIGN)) {
                if (reader.match(TokenType.LBRACE)) {
                    initializer = expressionParser.parseArrayInitializer();
                } else {
                    initializer = expressionParser.parseExpression();
                }
            }
            
            declarators.add(new LocalVariableDeclaration.VariableDeclarator(name, initializer, arrayDims));
        } while (reader.match(TokenType.COMMA));
        
        reader.consume(TokenType.SEMICOLON, "Expected ';' after variable declaration");
        
        return new LocalVariableDeclaration(token, modifiers, type, declarators, annotations);
    }
    
    public IfStatement parseIfStatement() {
        Token token = reader.previous();
        reader.consume(TokenType.LPAREN, "Expected '(' after 'if'");
        Expression condition = expressionParser.parseExpression();
        reader.consume(TokenType.RPAREN, "Expected ')' after condition");
        
        Statement thenStatement = parseStatement();
        Statement elseStatement = null;
        
        if (reader.match(TokenType.ELSE)) {
            elseStatement = parseStatement();
        }
        
        return new IfStatement(token, condition, thenStatement, elseStatement);
    }
    
    public WhileStatement parseWhileStatement() {
        Token token = reader.previous();
        reader.consume(TokenType.LPAREN, "Expected '(' after 'while'");
        Expression condition = expressionParser.parseExpression();
        reader.consume(TokenType.RPAREN, "Expected ')' after condition");
        
        Statement body = parseStatement();
        return new WhileStatement(token, condition, body);
    }
    
    public DoStatement parseDoStatement() {
        Token token = reader.previous();
        Statement body = parseStatement();
        
        reader.consume(TokenType.WHILE, "Expected 'while' after do body");
        reader.consume(TokenType.LPAREN, "Expected '(' after 'while'");
        Expression condition = expressionParser.parseExpression();
        reader.consume(TokenType.RPAREN, "Expected ')' after condition");
        reader.consume(TokenType.SEMICOLON, "Expected ';' after do-while");
        
        return new DoStatement(token, body, condition);
    }
    
    public Statement parseForStatement() {
        Token token = reader.previous();
        reader.consume(TokenType.LPAREN, "Expected '(' after 'for'");
        
        if (isForEachLoop()) {
            return parseForEachStatement(token);
        }
        
        List<Statement> inits = new ArrayList<>();
        if (!reader.check(TokenType.SEMICOLON)) {
            if (isLocalVariableDeclaration()) {
                inits.add(parseLocalVariableDeclaration());
            } else {
                do {
                    inits.add(parseExpressionStatement());
                } while (reader.match(TokenType.COMMA));
            }
        } else {
            reader.consume(TokenType.SEMICOLON, "Expected ';' after for init");
        }
        
        Expression condition = null;
        if (!reader.check(TokenType.SEMICOLON)) {
            condition = expressionParser.parseExpression();
        }
        reader.consume(TokenType.SEMICOLON, "Expected ';' after for condition");
        
        List<Expression> updates = new ArrayList<>();
        if (!reader.check(TokenType.RPAREN)) {
            do {
                updates.add(expressionParser.parseExpression());
            } while (reader.match(TokenType.COMMA));
        }
        reader.consume(TokenType.RPAREN, "Expected ')' after for clauses");
        
        Statement body = parseStatement();
        
        return new ForStatement(token, inits, condition, updates, body);
    }
    
    public ForEachStatement parseForEachStatement(Token token) {
        List<Annotation> annotations = modifierAndAnnotationParser.parseAnnotations();
        int modifiers = modifierAndAnnotationParser.parseModifiers();
        
        Type type;
        if (reader.match(TokenType.VAR)) {
            type = new Type(reader.previous(), "var", new ArrayList<>(), 0, new ArrayList<>());
        } else {
            type = typeParser.parseType();
        }
        
        String name = expressionParser.consumeIdentifier("Expected variable name");
        LocalVariableDeclaration.VariableDeclarator declarator = 
            new LocalVariableDeclaration.VariableDeclarator(name, null, 0);
        LocalVariableDeclaration variable = new LocalVariableDeclaration(
            token, modifiers, type, Arrays.asList(declarator), annotations);
        
        reader.consume(TokenType.COLON, "Expected ':' in for-each");
        Expression iterable = expressionParser.parseExpression();
        reader.consume(TokenType.RPAREN, "Expected ')' after for-each");
        
        Statement body = parseStatement();
        return new ForEachStatement(token, variable, iterable, body);
    }
    
    public SwitchStatement parseSwitchStatement() {
        Token token = reader.previous();
        reader.consume(TokenType.LPAREN, "Expected '(' after 'switch'");
        Expression expression = expressionParser.parseExpression();
        reader.consume(TokenType.RPAREN, "Expected ')' after expression");
        reader.consume(TokenType.LBRACE, "Expected '{' after switch");
        
        List<SwitchStatement.SwitchCase> cases = new ArrayList<>();
        
        while (!reader.check(TokenType.RBRACE) && !reader.check(TokenType.EOF)) {
            CaseLabel label = parseCaseLabel();
            boolean isArrow = reader.match(TokenType.ARROW);
            
            if (isArrow) {
                Statement body;
                if (reader.check(TokenType.LBRACE)) {
                    reader.match(TokenType.LBRACE);
                    body = parseBlock();
                } else if (!reader.check(TokenType.CASE) && !reader.check(TokenType.DEFAULT) &&
                          !reader.check(TokenType.RBRACE) && !reader.check(TokenType.EOF)) {
                    body = parseStatement();
                } else {
                    body = new EmptyStatement(reader.peek());
                }
                List<Statement> statements = new ArrayList<>();
                statements.add(body);
                cases.add(new SwitchStatement.SwitchCase(label, statements, true));
            } else {
                reader.consume(TokenType.COLON, "Expected ':' after case label");
                List<Statement> statements = new ArrayList<>();
                
                while (!reader.check(TokenType.CASE) && !reader.check(TokenType.DEFAULT) && 
                       !reader.check(TokenType.RBRACE) && !reader.check(TokenType.EOF)) {
                    statements.add(parseStatement());
                }
                
                cases.add(new SwitchStatement.SwitchCase(label, statements));
            }
        }
        
        reader.consume(TokenType.RBRACE, "Expected '}' after switch body");
        return new SwitchStatement(token, expression, cases);
    }
    
    public CaseLabel parseCaseLabel() {
        Token token = reader.peek();
        
        if (reader.match(TokenType.DEFAULT)) {
            return new CaseLabel(token, true, new ArrayList<>());
        }
        
        reader.consume(TokenType.CASE, "Expected 'case' or 'default'");
        List<Expression> values = new ArrayList<>();
        
        do {
            if (reader.check(TokenType.NULL)) {
                reader.advance();
                values.add(new LiteralExpression(reader.previous(), null));
            } else {
                values.add(expressionParser.parseExpression());
            }
        } while (reader.match(TokenType.COMMA));
        
        return new CaseLabel(token, false, values);
    }
    
    public ReturnStatement parseReturnStatement() {
        Token token = reader.previous();
        Expression expression = null;
        
        if (!reader.check(TokenType.SEMICOLON)) {
            expression = expressionParser.parseExpression();
        }
        
        reader.consume(TokenType.SEMICOLON, "Expected ';' after return");
        return new ReturnStatement(token, expression);
    }
    
    public ThrowStatement parseThrowStatement() {
        Token token = reader.previous();
        Expression expression = expressionParser.parseExpression();
        reader.consume(TokenType.SEMICOLON, "Expected ';' after throw");
        return new ThrowStatement(token, expression);
    }
    
    public TryStatement parseTryStatement() {
        Token token = reader.previous();
        
        List<TryStatement.ResourceDeclaration> resources = new ArrayList<>();
        if (reader.match(TokenType.LPAREN)) {
            resources = parseResources();
            reader.consume(TokenType.RPAREN, "Expected ')' after resources");
        }
        
        reader.consume(TokenType.LBRACE, "Expected '{' after try");
        BlockStatement tryBlock = parseBlock();
        
        List<CatchClause> catchClauses = new ArrayList<>();
        while (reader.match(TokenType.CATCH)) {
            catchClauses.add(parseCatchClause());
        }
        
        BlockStatement finallyBlock = null;
        if (reader.match(TokenType.FINALLY)) {
            reader.consume(TokenType.LBRACE, "Expected '{' after 'finally'");
            finallyBlock = parseBlock();
        }
        
        return new TryStatement(token, resources, tryBlock, catchClauses, finallyBlock);
    }
    
    public List<TryStatement.ResourceDeclaration> parseResources() {
        List<TryStatement.ResourceDeclaration> resources = new ArrayList<>();
        
        do {
            resources.add(parseResource());
        } while (reader.match(TokenType.SEMICOLON));
        
        return resources;
    }
    
    public TryStatement.ResourceDeclaration parseResource() {
        Token token = reader.peek();
        int save = reader.getCurrentPosition();
        List<Annotation> annotations = modifierAndAnnotationParser.parseAnnotations();
        int modifiers = modifierAndAnnotationParser.parseModifiers();

        Type type = null;
        String name = null;
        if (reader.match(TokenType.VAR)) {
            // Java 10+: try (var r = ...)
            Token varToken = reader.previous();
            type = new Type(varToken, "var", new ArrayList<>(), 0, new ArrayList<>());
            name = expressionParser.consumeIdentifier("Expected resource name");
            reader.consume(TokenType.ASSIGN, "var resource must be initialized");
            Expression expression = expressionParser.parseExpression();
            return new TryStatement.ResourceDeclaration(token, type, name, expression);
        }
        try {
            Type candidate = typeParser.parseType();
            if (reader.check(TokenType.IDENTIFIER) || isContextualIdentifier(reader.peek().getType())) {
                type = candidate;
                name = expressionParser.consumeIdentifier("Expected resource name");
            }
        } catch (Exception ignored) {
            // not a resource declaration; retry as an existing-variable resource
        }

        if (name == null) {
            // Java 9+: try (existingVariable) { ... }
            reader.setCurrentPosition(save);
            modifierAndAnnotationParser.parseAnnotations();
            name = expressionParser.consumeIdentifier("Expected resource name");
            Expression identifier = new cn.langlang.javanter.ast.expression.IdentifierExpression(token, name);
            return new TryStatement.ResourceDeclaration(token, null, name, identifier);
        }

        Expression expression = null;
        if (reader.match(TokenType.ASSIGN)) {
            expression = expressionParser.parseExpression();
        }
        
        return new TryStatement.ResourceDeclaration(token, type, name, expression);
    }

    private boolean isContextualIdentifier(TokenType type) {
        return cn.langlang.javanter.parser.RecordSyntax.isContextual(type);
    }
    
    public CatchClause parseCatchClause() {
        Token token = reader.previous();
        reader.consume(TokenType.LPAREN, "Expected '(' after 'catch'");
        
        List<Type> exceptionTypes = new ArrayList<>();
        Type firstType = typeParser.parseType();
        if (firstType.getName().equals("var")) {
            throw new Parser.ParseError(firstType.getToken(), "'var' is not allowed in catch clause");
        }
        exceptionTypes.add(firstType);
        
        while (reader.match(TokenType.PIPE)) {
            Type nextType = typeParser.parseType();
            if (nextType.getName().equals("var")) {
                throw new Parser.ParseError(nextType.getToken(), "'var' is not allowed in catch clause");
            }
            exceptionTypes.add(nextType);
        }
        
        String exceptionName = expressionParser.consumeIdentifier("Expected exception name");
        reader.consume(TokenType.RPAREN, "Expected ')' after catch parameter");
        
        reader.consume(TokenType.LBRACE, "Expected '{' after catch");
        BlockStatement body = parseBlock();
        
        return new CatchClause(token, exceptionTypes, exceptionName, body);
    }
    
    public SynchronizedStatement parseSynchronizedStatement() {
        Token token = reader.previous();
        reader.consume(TokenType.LPAREN, "Expected '(' after 'synchronized'");
        Expression lock = expressionParser.parseExpression();
        reader.consume(TokenType.RPAREN, "Expected ')' after lock");
        
        reader.consume(TokenType.LBRACE, "Expected '{' after synchronized");
        BlockStatement body = parseBlock();
        
        return new SynchronizedStatement(token, lock, body);
    }
    
    public AssertStatement parseAssertStatement() {
        Token token = reader.previous();
        Expression condition = expressionParser.parseExpression();
        Expression message = null;
        
        if (reader.match(TokenType.COLON)) {
            message = expressionParser.parseExpression();
        }
        
        reader.consume(TokenType.SEMICOLON, "Expected ';' after assert");
        return new AssertStatement(token, condition, message);
    }
    
    public BreakStatement parseBreakStatement() {
        Token token = reader.previous();
        String label = null;
        
        if (reader.check(TokenType.IDENTIFIER)) {
            label = reader.advance().getLexeme();
        }
        
        reader.consume(TokenType.SEMICOLON, "Expected ';' after break");
        return new BreakStatement(token, label);
    }
    
    public ContinueStatement parseContinueStatement() {
        Token token = reader.previous();
        String label = null;
        
        if (reader.check(TokenType.IDENTIFIER)) {
            label = reader.advance().getLexeme();
        }
        
        reader.consume(TokenType.SEMICOLON, "Expected ';' after continue");
        return new ContinueStatement(token, label);
    }
    
    public YieldStatement parseYieldStatement() {
        Token token = reader.previous();
        Expression value = expressionParser.parseExpression();
        reader.consume(TokenType.SEMICOLON, "Expected ';' after yield");
        return new YieldStatement(token, value);
    }
    
    public LabelStatement parseLabelStatement() {
        Token token = reader.peek();
        String label = reader.consume(TokenType.IDENTIFIER, "Expected label name").getLexeme();
        reader.consume(TokenType.COLON, "Expected ':' after label");
        
        Statement statement = parseStatement();
        return new LabelStatement(token, label, statement);
    }
    
    public ExpressionStatement parseExpressionStatement() {
        Token token = reader.peek();
        Expression expression = expressionParser.parseExpression();
        reader.consume(TokenType.SEMICOLON, "Expected ';' after expression");
        return new ExpressionStatement(token, expression);
    }
    
    private boolean checkIdentifier() {
        return reader.check(TokenType.IDENTIFIER);
    }
    
}
