package cn.langlang.javanter.parser;

import cn.langlang.javanter.ast.declaration.ConstructorDeclaration;
import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.declaration.RecordDeclaration;
import cn.langlang.javanter.ast.expression.AssignmentExpression;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.FieldAccessExpression;
import cn.langlang.javanter.ast.expression.IdentifierExpression;
import cn.langlang.javanter.ast.expression.ThisExpression;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.statement.BlockStatement;
import cn.langlang.javanter.ast.statement.ExpressionStatement;
import cn.langlang.javanter.ast.statement.Statement;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.lexer.TokenType;
import java.util.ArrayList;
import java.util.List;

/**
 * Helpers for the two record-constructor forms:
 * <ul>
 *   <li><b>compact canonical constructor</b>: {@code record R(int x) { R { ... } }}</li>
 *   <li><b>explicit canonical constructor</b>: {@code record R(int x) { R(int x) { this.x = x; } }}</li>
 * </ul>
 *
 * <p>A compact constructor is represented as an ordinary canonical constructor whose
 * body starts with the implicit component assignments ({@code this.x = x; ...}).</p>
 */
final class RecordSyntax {
    private RecordSyntax() {}

    static List<ParameterDeclaration> componentParameters(
            List<RecordDeclaration.RecordComponent> components) {
        List<ParameterDeclaration> parameters = new ArrayList<>();
        for (int i = 0; i < components.size(); i++) {
            RecordDeclaration.RecordComponent component = components.get(i);
            boolean last = i == components.size() - 1;
            parameters.add(new ParameterDeclaration(component.getType().getToken(), 0,
                    component.getType(), component.getName(),
                    last && component.isVarArgs(), component.getComponentAnnotations()));
        }
        return parameters;
    }

    static ConstructorDeclaration compactConstructor(Token token, int modifiers,
                                                     String recordName,
                                                     List<RecordDeclaration.RecordComponent> components,
                                                     BlockStatement userBody,
                                                     List<Annotation> annotations) {
        return compactConstructor(token, modifiers, recordName, components, userBody, annotations,
                new ArrayList<>());
    }

    static ConstructorDeclaration compactConstructor(Token token, int modifiers,
                                                     String recordName,
                                                     List<RecordDeclaration.RecordComponent> components,
                                                     BlockStatement userBody,
                                                     List<Annotation> annotations,
                                                     List<cn.langlang.javanter.ast.type.Type> exceptionTypes) {
        List<Statement> statements = new ArrayList<>();
        for (RecordDeclaration.RecordComponent component : components) {
            Expression target = new FieldAccessExpression(token,
                    new ThisExpression(token, null), component.getName());
            Expression value = new IdentifierExpression(token, component.getName());
            statements.add(new ExpressionStatement(token,
                    new AssignmentExpression(token, target, TokenType.ASSIGN, value)));
        }
        statements.addAll(userBody.getStatements());
        BlockStatement body = new BlockStatement(userBody.getToken(), statements);
        return new ConstructorDeclaration(token, modifiers, new ArrayList<>(), recordName,
                componentParameters(components), exceptionTypes, body, annotations);
    }

    static boolean isConstructorStart(TokenReader reader, String recordName) {
        if (reader.check(TokenType.IDENTIFIER) || isContextual(reader.peek().getType())) {
            String name = reader.peek().getLexeme();
            if (!recordName.equals(name)) {
                return false;
            }
            return reader.checkNext(TokenType.LPAREN) || reader.checkNext(TokenType.LBRACE)
                    || reader.checkNext(TokenType.THROWS);
        }
        return false;
    }

    static boolean isContextual(TokenType type) {
        return type == TokenType.VAR || type == TokenType.YIELD || type == TokenType.RECORD
                || type == TokenType.SEALED || type == TokenType.PERMITS
                || type == TokenType.NON_SEALED;
    }
}
