package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.SourceTypes;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.language.Symbols;
import cn.langlang.javanter.language.TypeEngine.Definition;
import cn.langlang.javanter.language.LanguageService.HostSymbol;
import cn.langlang.javanter.lexer.Token;
import cn.langlang.javanter.parser.ParsedSource;
import java.util.*;

/** Resolve uses by declaration token identity, including uses in reused AST blocks. */
public final class References extends StaticAnalyzer {
    private final Map<Token,Token> uses = new IdentityHashMap<>();
    private final Map<Type,Token> variables = new IdentityHashMap<>();
    private final Map<Token,String> declared = new IdentityHashMap<>();
    private final Map<Token,HostSymbol> hosts = new IdentityHashMap<>();

    private References(File file,Symbols symbols) {
        super(file,new HashMap<>(),new Interpreter(),symbols);
    }
    public static References collect(File file,Symbols symbols) {
        var refs = new References(file,symbols);
        var parsed = file.source();
        for (var imp:parsed.unit().getImports()) {
            if (imp.isStatic() || !imp.isAsterisk()) refs.bind(imp.getToken(),refs.types().typeDefinition(imp.ownerName()));
        }
        parsed.unit().getTypeDeclarations().forEach(refs::visitType);
        if (parsed instanceof ParsedSource.Snippet snippet) {
            refs.inStaticContext = true;
            snippet.statements().forEach(s -> s.accept(refs));
        }
        return refs;
    }
    public Map<Token,String> declarations() { return declared; }
    public Map<Token,Token> uses() { return uses; }
    public Map<Token,HostSymbol> hosts() { return hosts; }
    private void bind(Token token,Definition definition) {
        use(token,definition.token());
        if (token!=null && definition.host()!=null) hosts.put(token,definition.host());
    }
    private void declare(Token token,String name) {
        if (token!=null) { declared.put(token,name); uses.put(token,token); }
    }
    private void use(Token token,Token definition) { if (token!=null && definition!=null) uses.put(token,definition); }
    @Override void visitType(TypeDeclaration type) {
        declare(type.getToken(),type.getName());
        for (var parent:SourceTypes.parents(type)) checkType(parent);
        super.visitType(type);
    }
    @Override public Void visitFieldDeclaration(FieldDeclaration field) {
        declare(field.getToken(),field.getName());
        return super.visitFieldDeclaration(field);
    }
    @Override public Void visitMethodDeclaration(MethodDeclaration method) {
        declare(method.getToken(),method.getName());
        return super.visitMethodDeclaration(method);
    }
    @Override public Void visitConstructorDeclaration(ConstructorDeclaration ctor) {
        use(ctor.getToken(),currentClass.declaration.getToken());
        return super.visitConstructorDeclaration(ctor);
    }
    @Override void define(String name,Type type,Token token) {
        declare(token,name);
        if (type!=null) {
            type = new Type(type.getToken(),type.getName(),type.getTypeArguments(),type.getArrayDimensions(),type.getAnnotations());
            variables.put(type,token);
        }
        super.define(name,type,token);
    }
    @Override void checkType(Type type) {
        if (type==null) return;
        bind(type.getToken(),types().typeDefinition(type.getName()));
        for (var arg:type.getTypeArguments()) { checkType(arg.getType()); checkType(arg.getBoundType()); }
    }
    @Override public Void visitIdentifierExpression(IdentifierExpression id) {
        var name = id.getName();
        if (definedVariables.containsKey(name)) use(id.getToken(),variables.get(definedVariables.get(name)));
        else bind(id.getToken(),types().valueDefinition(null,name));
        return null;
    }
    @Override public Void visitMethodInvocationExpression(MethodInvocationExpression call) {
        bind(call.getToken(),types().methodDefinition(call));
        if (call.getTarget()!=null) call.getTarget().accept(this);
        call.getArguments().forEach(a -> a.accept(this));
        return null;
    }
    @Override public Void visitFieldAccessExpression(FieldAccessExpression field) {
        bind(field.getToken(),types().valueDefinition(field.getTarget(),field.getFieldName()));
        return field.getTarget().accept(this);
    }
    @Override public Void visitCastExpression(CastExpression node) {
        checkType(node.getType());
        return super.visitCastExpression(node);
    }
}
