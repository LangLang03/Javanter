package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.language.Symbols;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.parser.ParsedSource;
import java.util.*;

/** Walk only the active document, reusing Lint's block, loop, pattern and lambda scopes. */
public final class CursorScope extends StaticAnalyzer {
    private final Token cursor;
    private Expression receiver;

    private CursorScope(ParsedSource source, Token cursor, Symbols project,String file) {
        super(new File(file,source),new HashMap<>(),new Interpreter(),project);
        this.cursor = cursor;
    }

    public static CursorScope find(ParsedSource source, Token cursor, Symbols project,String file) {
        var scope = new CursorScope(source,cursor,project,file);
        try {
            source.unit().getTypeDeclarations().forEach(scope::visitType);
            if (source instanceof ParsedSource.Snippet snippet) {
                scope.inStaticContext = true;
                scope.definedVariables.put("args", new Type(cursor,"String",null,1,null));
                for (var stmt : snippet.statements()) stmt.accept(scope);
            }
            return null;
        } catch (Found found) { return found.result; }
    }

    // Snapshot before leaving the visitor: finally blocks may unwind nested lexical scopes.
    private static final class Found extends RuntimeException {
        final CursorScope result;
        Found(CursorScope result) { super(null,null,false,false); this.result = result; }
    }
    private Map<String,Type> locals;
    private void found(Expression target) {
        receiver = target;
        locals = new HashMap<>(definedVariables);
        throw new Found(this);
    }
    public Map<String,Type> locals() { return locals; }
    public Expression receiver() { return receiver; }
    public String owner() { return currentClass == null ? null : currentClass.name; }
    public boolean isStatic() { return inStaticContext; }
    public Set<String> parameters() { return typeParameters; }
    public List<TypeDeclaration> localClasses() {
        var result = new ArrayList<TypeDeclaration>();
        localTypes.values().forEach(type -> result.add(type.declaration));
        return result;
    }

    // The resolver handles types after this pass. Avoid host lookups for every incomplete name.
    @Override void checkType(Type type) {}
    @Override public Void visitIdentifierExpression(IdentifierExpression node) {
        if (node.getToken() == cursor) found(null);
        return null;
    }
    @Override public Void visitFieldAccessExpression(FieldAccessExpression node) {
        if (node.getToken() == cursor) found(node.getTarget());
        return node.getTarget().accept(this);
    }
    @Override public Void visitMethodInvocationExpression(MethodInvocationExpression node) {
        if (node.getToken() == cursor) found(node.getTarget());
        if (node.getTarget() != null) node.getTarget().accept(this);
        for (int i=0;i<node.getArguments().size();i++) {
            var arg = node.getArguments().get(i);
            if (arg instanceof LambdaExpression lambda) {
                var expected = types().lambdaParameters(node,i);
                var old = new HashMap<>(definedVariables);
                for (int j=0;j<lambda.getParameters().size();j++) {
                    var p = lambda.getParameters().get(j);
                    definedVariables.put(p.getName(),p.getType()!=null || j>=expected.size()?p.getType():expected.get(j));
                }
                if (lambda.getBody()!=null) lambda.getBody().accept(this);
                definedVariables.clear();
                definedVariables.putAll(old);
            } else arg.accept(this);
        }
        return null;
    }
    @Override public Void visitMethodReferenceExpression(MethodReferenceExpression node) {
        if (node.getToken() == cursor) found(node.getTarget());
        return super.visitMethodReferenceExpression(node);
    }
}
