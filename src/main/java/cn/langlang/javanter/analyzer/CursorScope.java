package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.CaseLabel;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.language.Symbols;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.parser.ParsedSource;
import cn.langlang.javanter.runtime.ClassLoading;
import java.util.*;

/** Walk only the active document, reusing Lint's block, loop, pattern and lambda scopes. */
public final class CursorScope extends StaticAnalyzer {
    private final Token cursor;
    private Expression receiver;
    private final ArrayDeque<MethodInvocationExpression> calls = new ArrayDeque<>();
    private final ArrayDeque<NewObjectExpression> creations = new ArrayDeque<>();
    private int argument = -1;
    private boolean inCaseLabel;
    private Type caseSelector;
    private String anonymousParent;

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
    private String ownerName;
    private boolean staticAtCursor;
    private boolean caseLabelAtCursor;
    private Type caseSelectorAtCursor;
    private MethodInvocationExpression callAtCursor;
    private NewObjectExpression creationAtCursor;
    private String anonymousParentAtCursor;
    private List<cn.langlang.javanter.ast.base.ASTNode> anonymousBodyAtCursor;
    private int argumentAtCursor = -1;
    private void found(Expression target) {
        receiver = target;
        locals = new HashMap<>(definedVariables);
        // Capture the enclosing context with the snapshot. Switch scopes are restored
        // while Found unwinds, so reading the live fields afterwards would be stale.
        ownerName = currentClass == null ? null : currentClass.name;
        if (ownerName != null && ownerName.endsWith("$anonymous") && anonymousParent != null) {
            anonymousParentAtCursor = qualify(anonymousParent);
            anonymousBodyAtCursor = creations.isEmpty() ? null : creations.peek().getAnonymousClassBody();
        }
        staticAtCursor = inStaticContext;
        caseLabelAtCursor = inCaseLabel;
        caseSelectorAtCursor = inCaseLabel ? caseSelector : null;
        callAtCursor = calls.peek();
        creationAtCursor = creations.peek();
        argumentAtCursor = argument;
        throw new Found(this);
    }
    private static String qualify(String name) {
        var type = ClassLoading.loadClassOrNull(name);
        if (type == null) type = ClassLoading.resolveCommonClass(name);
        return type == null ? name : type.getName();
    }
    public Map<String,Type> locals() { return locals; }
    public Expression receiver() { return receiver; }
    public String owner() { return ownerName; }
    public boolean isStatic() { return staticAtCursor; }
    public boolean caseLabel() { return caseLabelAtCursor; }
    public Type caseSelector() { return caseSelectorAtCursor; }
    public MethodInvocationExpression call() { return callAtCursor; }
    public NewObjectExpression creation() { return creationAtCursor; }
    public String anonymousParent() { return anonymousParentAtCursor; }
    public List<cn.langlang.javanter.ast.base.ASTNode> anonymousBody() { return anonymousBodyAtCursor; }
    public int argument() { return argumentAtCursor; }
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
        calls.push(node);
        try {
            for (int i=0;i<node.getArguments().size();i++) {
                int previousArgument = argument;
                argument = i;
                var arg = node.getArguments().get(i);
                if (arg instanceof LambdaExpression lambda) {
                    var expected = types().lambdaParameters(node,i);
                    var old = new HashMap<>(definedVariables);
                    for (int j=0;j<lambda.getParameters().size();j++) {
                        var p = lambda.getParameters().get(j);
                        var declared = p.getType();
                        // `(var x) ->` behaves like an untyped parameter: use the target type.
                        if (declared != null && "var".equals(declared.getName())) declared = null;
                        definedVariables.put(p.getName(),declared!=null || j>=expected.size()?declared:expected.get(j));
                    }
                    if (lambda.getBody()!=null) lambda.getBody().accept(this);
                    definedVariables.clear();
                    definedVariables.putAll(old);
                } else arg.accept(this);
                argument = previousArgument;
            }
        } finally {
            calls.pop();
        }
        return null;
    }
    @Override public Void visitNewObjectExpression(NewObjectExpression node) {
        var previousParent = anonymousParent;
        anonymousParent = node.getType() == null ? null : node.getType().getName();
        creations.push(node);
        try {
            // The analyzer already walks arguments and the anonymous body, including
            // the synthetic class that makes `this` inside that body resolve.
            return super.visitNewObjectExpression(node);
        } finally {
            creations.pop();
            anonymousParent = previousParent;
        }
    }
    @Override public Void visitSwitchStatement(SwitchStatement node) {
        var previous = caseSelector;
        caseSelector = typeOf(node.getExpression());
        try { return super.visitSwitchStatement(node); } finally { caseSelector = previous; }
    }
    @Override public Void visitSwitchExpression(SwitchExpression node) {
        var previous = caseSelector;
        caseSelector = typeOf(node.getSelector());
        try { return super.visitSwitchExpression(node); } finally { caseSelector = previous; }
    }
    @Override public Void visitCaseLabel(CaseLabel node) {
        boolean previous = inCaseLabel;
        inCaseLabel = true;
        try { return super.visitCaseLabel(node); } finally { inCaseLabel = previous; }
    }
    @Override public Void visitMethodReferenceExpression(MethodReferenceExpression node) {
        if (node.getToken() == cursor) found(node.getTarget());
        return super.visitMethodReferenceExpression(node);
    }
    private Type typeOf(Expression expression) {
        return expression == null ? null : types().inferred(expression);
    }
}
