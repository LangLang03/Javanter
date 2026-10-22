package cn.langlang.javanter.parser;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.type.*;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.lexer.TokenType;
import java.util.*;

/**
 * Parser for object/array creation expressions ({@code new ...}, anonymous classes,
 * array initializers).
 *
 * <p>Extracted from the Pratt {@code ExpressionParser} to keep operator precedence
 * handling separate from creation-expression grammar.</p>
 */
class NewExpressionParser {
    private final TokenReader reader;
    private final ModifierAndAnnotationParser modifierAndAnnotationParser;
    private final TypeParser typeParser;
    private final ExpressionParser owner;
    private DeclarationParser declarationParser;

    NewExpressionParser(TokenReader reader, ModifierAndAnnotationParser modifierAndAnnotationParser,
                        TypeParser typeParser, ExpressionParser owner) {
        this.reader = reader;
        this.modifierAndAnnotationParser = modifierAndAnnotationParser;
        this.typeParser = typeParser;
        this.owner = owner;
    }

    void setDeclarationParser(DeclarationParser declarationParser) {
        this.declarationParser = declarationParser;
    }

    public Expression parseNewExpression() {
        Token token = reader.previous();
        
        List<Annotation> annotations = modifierAndAnnotationParser.parseAnnotations();

        // Explicit constructor type arguments: new <String>Foo(...)
        List<TypeArgument> explicitTypeArguments = new ArrayList<>();
        if (reader.match(TokenType.LT)) {
            explicitTypeArguments = typeParser.parseTypeArguments();
        }
        Token typeToken = reader.peek();
        
        String name;
        if (reader.match(TokenType.INT)) name = "int";
        else if (reader.match(TokenType.LONG)) name = "long";
        else if (reader.match(TokenType.SHORT)) name = "short";
        else if (reader.match(TokenType.BYTE)) name = "byte";
        else if (reader.match(TokenType.CHAR)) name = "char";
        else if (reader.match(TokenType.BOOLEAN)) name = "boolean";
        else if (reader.match(TokenType.FLOAT)) name = "float";
        else if (reader.match(TokenType.DOUBLE)) name = "double";
        else {
            name = owner.parseQualifiedName();
        }
        
        List<TypeArgument> typeArguments = new ArrayList<>();
        if (reader.match(TokenType.LT)) {
            typeArguments = typeParser.parseTypeArguments();
        }
        
        Type type = new Type(typeToken, name, typeArguments, 0, annotations);
        
        if (reader.match(TokenType.LBRACKET)) {
            return parseNewArrayExpression(token, type);
        }
        
        if (reader.match(TokenType.LBRACE)) {
            ArrayInitializerExpression initializer = parseArrayInitializer();
            return new NewArrayExpression(token, type, new ArrayList<>(), initializer);
        }
        
        return parseNewObjectExpression(token, type, explicitTypeArguments);
    }

    public Expression parseNewObjectExpression(Token token, Type type) {
        return parseNewObjectExpression(token, type, new ArrayList<>());
    }
    
    private Expression parseNewArrayExpression(Token token, Type type) {
        List<Expression> dimensions = new ArrayList<>();
        
        if (!reader.check(TokenType.RBRACKET)) {
            dimensions.add(owner.parseExpression());
        }
        reader.consume(TokenType.RBRACKET, "Expected ']' after dimension");
        
        while (reader.match(TokenType.LBRACKET)) {
            if (!reader.check(TokenType.RBRACKET)) {
                dimensions.add(owner.parseExpression());
            }
            reader.consume(TokenType.RBRACKET, "Expected ']' after dimension");
        }
        
        ArrayInitializerExpression initializer = null;
        if (reader.match(TokenType.LBRACE)) {
            initializer = parseArrayInitializer();
        }
        
        return new NewArrayExpression(token, type, dimensions, initializer);
    }
    
    public Expression parseNewObjectExpression(Token token, Type type,
                                               List<TypeArgument> explicitTypeArguments) {
        List<TypeArgument> typeArgs = new ArrayList<>(explicitTypeArguments);
        if (typeArgs.isEmpty() && reader.match(TokenType.LT)) {
            typeArgs = typeParser.parseTypeArguments();
        }
        
        reader.consume(TokenType.LPAREN, "Expected '(' after type");
        List<Expression> arguments = new ArrayList<>();
        if (!reader.check(TokenType.RPAREN)) {
            arguments = owner.parseArgumentList();
        }
        reader.consume(TokenType.RPAREN, "Expected ')' after arguments");
        
        List<ASTNode> anonymousClassBody = null;
        if (reader.match(TokenType.LBRACE)) {
            anonymousClassBody = new ArrayList<>();
            while (!reader.check(TokenType.RBRACE) && !reader.check(TokenType.EOF)) {
                anonymousClassBody.add(declarationParser.parseClassMember(type.getName()));
            }
            reader.consume(TokenType.RBRACE, "Expected '}' after anonymous class body");
        }
        
        return new NewObjectExpression(token, type, typeArgs, arguments, anonymousClassBody);
    }
    
    public Expression parseInnerClassCreation(Expression target) {
        Token token = reader.previous();
        Type type = typeParser.parseType();
        
        List<TypeArgument> typeArgs = new ArrayList<>();
        if (reader.match(TokenType.LT)) {
            typeArgs = typeParser.parseTypeArguments();
        }
        
        reader.consume(TokenType.LPAREN, "Expected '(' after type");
        List<Expression> arguments = new ArrayList<>();
        if (!reader.check(TokenType.RPAREN)) {
            arguments = owner.parseArgumentList();
        }
        reader.consume(TokenType.RPAREN, "Expected ')' after arguments");
        
        return new NewObjectExpression(token, type, typeArgs, arguments, null);
    }
    
    public ArrayInitializerExpression parseArrayInitializer() {
        Token token = reader.previous();
        List<Expression> elements = new ArrayList<>();
        
        if (!reader.check(TokenType.RBRACE)) {
            do {
                if (reader.match(TokenType.LBRACE)) {
                    elements.add(parseArrayInitializer());
                } else {
                    elements.add(owner.parseExpression());
                }
            } while (reader.match(TokenType.COMMA));
        }
        
        reader.consume(TokenType.RBRACE, "Expected '}' after array initializer");
        return new ArrayInitializerExpression(token, elements);
    }
    
}
