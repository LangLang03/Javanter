package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.parser.ParsedSource;
import cn.langlang.javanter.language.Symbols;
import cn.langlang.javanter.language.CallBinding;
import cn.langlang.javanter.language.TypeEngine;
import java.util.*;
import java.util.stream.Collectors;
import static cn.langlang.javanter.analyzer.Diagnostic.Code.*;

/** One visitor per source, with a shared index built before visiting any bodies. */
public class StaticAnalyzer extends AnalyzerState {
    public record File(String name, ParsedSource source) {}

    private record Scope(Map<String, Type> variables, Map<String, TypeInfo> types) {}
    private TypeInfo switchEnum;
    private Expression constructorStart;
    private Type currentReturnType;
    private final Set<String> classTypeParameters = new HashSet<>();

    private final CompilationUnit unit;
    private final Symbols symbols;
    private Map<MethodInvocationExpression,CallBinding> bindings;
    private TypeEngine resolver;
    private TypeInfo lexicalOwner;
    private boolean staticScope;
    StaticAnalyzer(File file, Map<String, TypeInfo> classes, Interpreter engine, Symbols symbols) {
        super(file.name(), file.source().unit(), classes, engine);
        this.unit = file.source().unit();
        this.symbols = symbols;
    }
    public TypeEngine types() {
        if (resolver==null || lexicalOwner!=currentClass || staticScope!=inStaticContext) {
            lexicalOwner = currentClass;
            staticScope = inStaticContext;
            resolver = new TypeEngine(symbols,unit,currentFileName,currentClass==null?null:currentClass.name,
                    inStaticContext,definedVariables);
            localTypes.values().forEach(t -> resolver.local(t.declaration));
        }
        return resolver;
    }

    public static Analysis analyze(ParsedSource source, String fileName) {
        return analyze(Collections.singletonList(new File(fileName, source)), new Interpreter(), Collections.singleton("args"));
    }

    public static Analysis analyze(List<File> files, Interpreter engine, Set<String> inputs) {
        return Analysis.combine(analyzeFiles(files, engine, inputs));
    }

    /** One report per input position, even when several inputs have the same display name. */
    public static List<Analysis> analyzeFiles(List<File> files, Interpreter engine, Set<String> inputs) {
        var symbols = new Symbols();
        for (var file:files) symbols.add(file.name(),file.source().unit());
        return analyzeFiles(files,engine,inputs,symbols,Collections.emptyMap());
    }

    public static Analysis linkCalls(List<File> files, Interpreter engine) {
        var symbols = new Symbols();
        for (var file:files) symbols.add(file.name(),file.source().unit());
        var selected = new IdentityHashMap<MethodInvocationExpression,CallBinding>();
        var report = Analysis.combine(analyzeFiles(files,engine,Collections.emptySet(),symbols,Collections.emptyMap(),selected));
        if (!report.hasErrors()) engine.linkCalls(selected);
        return report;
    }
    public static List<Analysis> analyzeFiles(List<File> files, Interpreter engine, Set<String> inputs,
                                               Symbols symbols, Map<String,Analysis> unchanged) {
        return analyzeFiles(files,engine,inputs,symbols,unchanged,null);
    }
    private static List<Analysis> analyzeFiles(List<File> files, Interpreter engine, Set<String> inputs,
                                               Symbols symbols, Map<String,Analysis> unchanged,
                                               Map<MethodInvocationExpression,CallBinding> bindings) {
        Map<String, TypeInfo> classes = new LinkedHashMap<>();
        var visitors = files.stream().map(file -> new StaticAnalyzer(file, classes, engine, symbols)).collect(Collectors.toList());
        for (var visitor : visitors) visitor.declarations.values().forEach(visitor::linkParents);
        var reports = new ArrayList<Analysis>();
        var position = Comparator.comparingInt(Diagnostic::line).thenComparingInt(Diagnostic::column);
        for (int i = 0; i < files.size(); i++) {
            var cached = unchanged.get(files.get(i).name());
            if (cached!=null) { reports.add(cached); continue; }
            var visitor = visitors.get(i);
            visitor.bindings = bindings;
            var source = files.get(i).source();
            source.unit().getImports().forEach(imp -> imp.accept(visitor));
            source.unit().getTypeDeclarations().forEach(visitor::visitType);
            if (source instanceof ParsedSource.Snippet snippet) {
                inputs.forEach(input -> visitor.definedVariables.put(input, null));
                visitor.inStaticContext = true;
                snippet.statements().forEach(statement -> statement.accept(visitor));
            }
            visitor.errors.sort(position);
            visitor.warnings.sort(position);
            reports.add(new Analysis(visitor.errors, visitor.warnings));
        }
        return reports;
    }

    void visitType(TypeDeclaration type) {
        var previous = currentClass;
        var previousParameters = new HashSet<>(typeParameters);
        var previousClassParameters = new HashSet<>(classTypeParameters);
        var previousMethod = currentMethod;
        currentClass = declarations.get(type);
        currentMethod = null;
        type.getTypeParameters().forEach(p -> {
            typeParameters.add(p.getName());
            classTypeParameters.add(p.getName());
        });
        type.getTypeParameters().forEach(p -> p.getBounds().forEach(this::checkType));
        type.accept(this);
        SourceTypes.nested(type).forEach(this::visitType);
        typeParameters.clear();
        typeParameters.addAll(previousParameters);
        classTypeParameters.clear();
        classTypeParameters.addAll(previousClassParameters);
        currentMethod = previousMethod;
        currentClass = previous;
    }

    /** Validates generic type arguments in addition to the analyzer's basic name checks. */
    @Override
    void checkType(Type type) {
        super.checkType(type);
        if (type == null) return;
        if (inStaticContext && classTypeParameters.contains(type.getName()))
            addError(type, STATIC_CONTEXT, "Cannot use type parameter '" + type.getName() + "' from static context");
        if (type.getTypeArguments().isEmpty()) return;
        var problem = types().typeArgumentProblem(type);
        if (problem != null) addError(type, INCOMPATIBLE_TYPE, problem);
    }

    @Override
    public Void visitClassDeclaration(ClassDeclaration node) {
        int modifiers = node.getModifiers();
        if ((modifiers & Modifier.SEALED) != 0 && node.getPermittedSubtypes().isEmpty()) {
            warn(node, MISSING_PERMITS, "Sealed class should have a permits clause");
        }
        if ((modifiers & Modifier.NON_SEALED) != 0 && (modifiers & Modifier.FINAL) != 0) {
            warn(node, INVALID_MODIFIERS, "Class cannot be both non-sealed and final");
        }
        node.getFields().forEach(field -> field.accept(this));
        node.getMethods().forEach(method -> method.accept(this));
        node.getConstructors().forEach(ctor -> ctor.accept(this));
        node.getInitializers().forEach(init -> init.accept(this));
        return null;
    }

    @Override
    public Void visitInterfaceDeclaration(InterfaceDeclaration node) {
        node.getConstants().forEach(field -> field.accept(this));
        node.getMethods().forEach(method -> method.accept(this));
        return null;
    }

    @Override
    public Void visitEnumDeclaration(EnumDeclaration node) {
        for (EnumConstant constant : node.getConstants()) {
            constant.getArguments().forEach(arg -> arg.accept(this));
            var body = constant.getAnonymousClass();
            if (body != null) {
                body.getFields().forEach(field -> field.accept(this));
                body.getMethods().forEach(method -> method.accept(this));
            }
        }
        node.getFields().forEach(field -> field.accept(this));
        node.getMethods().forEach(method -> method.accept(this));
        node.getConstructors().forEach(ctor -> ctor.accept(this));
        node.getInitializers().forEach(init -> init.accept(this));
        return null;
    }

    @Override
    public Void visitRecordDeclaration(RecordDeclaration node) {
        node.getComponents().forEach(component -> checkType(component.getType()));
        node.getStaticFields().forEach(field -> field.accept(this));
        node.getMethods().forEach(method -> method.accept(this));
        node.getConstructors().forEach(ctor -> ctor.accept(this));
        node.getInitializers().forEach(init -> init.accept(this));
        return null;
    }

    @Override
    public Void visitFieldDeclaration(FieldDeclaration node) {
        boolean previous = inStaticContext;
        inStaticContext = (node.getModifiers() & Modifier.STATIC) != 0
                || currentClass.declaration instanceof InterfaceDeclaration;
        checkType(node.getType());
        initializer(node.getType(), node.getInitializer());
        if (node.getInitializer() != null) {
            var problem = types().assignmentProblem(node.getType(), node.getInitializer());
            if (problem != null) addError(node.getInitializer(), INCOMPATIBLE_TYPE, problem);
        }
        inStaticContext = previous;
        return null;
    }

    @Override
    public Void visitMethodDeclaration(MethodDeclaration node) {
        if (currentClass.declaration instanceof InterfaceDeclaration && (node.getModifiers() & Modifier.PRIVATE) != 0
                && (node.getModifiers() & Modifier.STATIC) == 0 && node.getBody() == null) {
            warn(node, MISSING_BODY, "Private interface method should have a body");
        }
        method(node.getName(), (node.getModifiers() & Modifier.STATIC) != 0, node.getTypeParameters(),
                node.getReturnType(), node.getParameters(), node.getBody());
        return null;
    }

    @Override
    public Void visitConstructorDeclaration(ConstructorDeclaration node) {
        var previousStart = constructorStart;
        var body = node.getBody();
        constructorStart = body != null && !body.getStatements().isEmpty()
                && body.getStatements().get(0) instanceof ExpressionStatement first ? first.getExpression() : null;
        method(node.getName(), false, node.getTypeParameters(), null, node.getParameters(), body);
        constructorStart = previousStart;
        return null;
    }

    private static Type array(Type type,int dimensions) {
        return type==null || dimensions==0 ? type : new Type(type.getToken(),type.getName(),type.getTypeArguments(),
                type.getArrayDimensions()+dimensions,type.getAnnotations());
    }
    Type parameterType(ParameterDeclaration param) { return array(param.getType(),param.isVarArgs()?1:0); }

    void define(String name, Type type, cn.langlang.javanter.lexer.Token token) {
        definedVariables.put(name,type);
    }

    private void method(String name, boolean isStatic, List<TypeParameter> generics, Type result,
                        List<ParameterDeclaration> parameters, BlockStatement body) {
        var previousMethod = currentMethod;
        boolean previousStatic = inStaticContext;
        var previousVars = scope();
        var previousTypes = new HashSet<>(typeParameters);
        var previousReturnType = currentReturnType;
        currentMethod = name;
        inStaticContext = isStatic;
        generics.forEach(p -> {
            typeParameters.add(p.getName());
            p.getBounds().forEach(this::checkType);
        });
        currentReturnType = result;
        checkType(result);
        for (var param : parameters) {
            checkType(param.getType());
            define(param.getName(), parameterType(param),param.getToken());
        }
        if (body != null) body.accept(this);
        restoreScope(previousVars);
        typeParameters.clear();
        typeParameters.addAll(previousTypes);
        currentReturnType = previousReturnType;
        currentMethod = previousMethod;
        inStaticContext = previousStatic;
    }

    @Override
    public Void visitInitializerBlock(InitializerBlock node) {
        boolean previous = inStaticContext;
        inStaticContext = node.isStatic();
        if (node.getBody() != null) node.getBody().accept(this);
        inStaticContext = previous;
        return null;
    }

    private void initializer(Type type, Expression value) {
        if (value == null) return;
        value.accept(this);
        if (value instanceof LiteralExpression literal && type != null && !type.isArray() && primitive(type.getName())) {
            Object raw = literal.getValue();
            if (raw == null || raw instanceof String || (raw instanceof Boolean) != type.getName().equals("boolean")) {
                addError(value, INCOMPATIBLE_TYPE, "Cannot initialize '" + type.getName() + "' with "
                        + (raw == null ? "null" : raw.getClass().getSimpleName()));
            }
        }
    }

    @Override
    public Void visitLocalVariableDeclaration(LocalVariableDeclaration node) {
        Type type = node.getType();
        checkType(type);
        for (var declarator : node.getDeclarators()) {
            if (type != null && "var".equals(type.getName()) && declarator.getInitializer() == null) {
                addError(node, MISSING_INITIALIZER, "Variable declared with 'var' must have an initializer");
            }
            initializer(type, declarator.getInitializer());
            Type declared = array(type,declarator.getArrayDimensions());
            if (type!=null && "var".equals(type.getName()) && declarator.getInitializer()!=null) {
                Type inferred = types().inferred(declarator.getInitializer());
                if (inferred!=null) declared = inferred;
            }
            if (declarator.getInitializer() != null) {
                var problem = types().assignmentProblem(declared, declarator.getInitializer());
                if (problem != null) addError(declarator.getInitializer(), INCOMPATIBLE_TYPE, problem);
            }
            define(declarator.getName(), declared,declarator.getToken());
        }
        return null;
    }

    @Override
    public Void visitLocalClassDeclarationStatement(LocalClassDeclarationStatement node) {
        var type = node.getTypeDeclaration();
        registerLocal(type, type.getName(), currentClass);
        visitType(type);
        return null;
    }

    private void registerLocal(TypeDeclaration type, String key, TypeInfo enclosing) {
        var info = new TypeInfo(key, type, enclosing);
        declarations.put(type, info);
        resolver = null;
        localTypes.put(key, info);
        linkParents(info);
        for (var nested : SourceTypes.nested(type)) registerLocal(nested, key + "." + nested.getName(), info);
    }

    @Override
    public Void visitLabelStatement(LabelStatement node) {
        node.getStatement().accept(this);
        return null;
    }

    @Override
    public Void visitBlockStatement(BlockStatement node) {
        var previous = scope();
        for (ASTNode stmt : node.getStatements()) stmt.accept(this);
        restoreScope(previous);
        return null;
    }

    @Override
    public Void visitIdentifierExpression(IdentifierExpression node) {
        String name = node.getName();
        if (variable(name)) return null;
        Boolean isStatic = field(name);
        if (isStatic != null) {
            if (inStaticContext && !isStatic) {
                addError(node, STATIC_CONTEXT, "Cannot access non-static field '" + name + "' from static context");
            }
        } else if (!name.equals("PI") && !name.equals("E") && !knownType(name, node)) {
            addError(node, UNKNOWN_SYMBOL, "Cannot resolve symbol '" + name + "'");
        }
        return null;
    }

    @Override
    public Void visitThisExpression(ThisExpression node) {
        if (inStaticContext) addError(node, STATIC_CONTEXT, "Cannot use 'this' in static context");
        return null;
    }

    @Override
    public Void visitSuperExpression(SuperExpression node) {
        if (inStaticContext) addError(node, STATIC_CONTEXT, "Cannot use 'super' in static context");
        return null;
    }

    private String typeName(Expression target) {
        String name = dottedName(target);
        if (name == null) return null;
        int dot = name.indexOf('.');
        String root = dot < 0 ? name : name.substring(0, dot);
        return definedVariables.containsKey(root) || field(root) != null ? null : name;
    }

    private TypeInfo instanceType(Expression target) {
        while (target instanceof ParenthesizedExpression parens) target = parens.getExpression();
        if (target instanceof ThisExpression self && self.getClassName() == null) return currentClass;
        Type type = null;
        if (target instanceof IdentifierExpression id) type = definedVariables.get(id.getName());
        if (target instanceof NewObjectExpression created && created.getAnonymousClassBody() == null) {
            type = created.getType();
        }
        if (type == null && (target instanceof MethodInvocationExpression || target instanceof ArrayAccessExpression
                || target instanceof CastExpression)) type = types().inferred(target);
        if (type == null || type.isArray() || typeParameters.contains(type.getName())) return null;
        return scriptType(type.getName());
    }

    @Override
    public Void visitFieldAccessExpression(FieldAccessExpression node) {
        String dotted = typeName(node);
        if (dotted != null && knownType(dotted, node)) return null;
        node.getTarget().accept(this);
        String target = typeName(node.getTarget());
        var owner = target == null ? instanceType(node.getTarget()) : scriptType(target);
        if (owner == null && target != null && hostType(target) != null) {
            checkHostField(node, hostType(target));
        } else if (owner != null) {
            String name = node.getFieldName();
            Boolean isStatic = owner.field(name);
            if (isStatic == null) {
                addError(node, UNKNOWN_FIELD, "Cannot resolve field '" + name + "' in '" + owner.name + "'");
            } else if (target != null && !isStatic) {
                addError(node, STATIC_CONTEXT, "Cannot access non-static field '" + name + "' from class '" + target + "'");
            }
        }
        return null;
    }

    @Override
    public Void visitMethodInvocationExpression(MethodInvocationExpression node) {
        String name = node.getMethodName();
        if ("this".equals(name) || "super".equals(name)) {
            if (node != constructorStart) addError(node, CONSTRUCTOR_POSITION,
                    "Constructor invocation '" + name + "(...)' must be the first statement of a constructor");
        } else if (node.getTarget() == null) {
            checkMethod(node, currentClass, false);
            bindOverload(node,currentClass);
        } else {
            node.getTarget().accept(this);
            String target = typeName(node.getTarget());
            var owner = target == null ? instanceType(node.getTarget()) : scriptType(target);
            if (owner != null) { checkMethod(node, owner, target != null); bindOverload(node,owner); }
            else checkHostMethod(node, target == null ? null : hostType(target));
        }
        node.getArguments().forEach(arg -> arg.accept(this));
        var typeProblem = types().methodTypeArgumentProblem(node);
        if (typeProblem != null) addError(node, INCOMPATIBLE_TYPE, typeProblem);
        else {
            var callProblem = types().callProblem(node);
            if (callProblem != null) addError(node, INCOMPATIBLE_TYPE, callProblem);
        }
        return null;
    }

    private void bindOverload(MethodInvocationExpression call,TypeInfo owner) {
        if (bindings==null || owner==null || owner.declaration==null) return;
        var candidates = new ArrayList<TypeInfo.Signature>();
        owner.collectMethods(call.getMethodName(),candidates,new HashSet<>());
        if (candidates.size()<2) return;
        var binding = types().binding(call);
        if (binding!=null) bindings.put(call,binding);
    }

    @Override
    public Void visitBinaryExpression(BinaryExpression node) {
        node.getLeft().accept(this);
        node.getRight().accept(this);
        return null;
    }

    @Override
    public Void visitUnaryExpression(UnaryExpression node) {
        if (node.getOperator() == TokenType.PLUSPLUS || node.getOperator() == TokenType.MINUSMINUS) {
            checkTarget(node.getOperand());
        }
        node.getOperand().accept(this);
        return null;
    }

    private void checkTarget(Expression target) {
        while (target instanceof ParenthesizedExpression parens) target = parens.getExpression();
        if (!(target instanceof IdentifierExpression || target instanceof FieldAccessExpression
                || target instanceof ArrayAccessExpression)) {
            addError(target, INVALID_TARGET, "Invalid assignment target");
        }
    }

    @Override
    public Void visitAssignmentExpression(AssignmentExpression node) {
        checkTarget(node.getTarget());
        node.getTarget().accept(this);
        Type type = node.getOperator() == TokenType.ASSIGN && node.getTarget() instanceof IdentifierExpression id
                ? definedVariables.get(id.getName()) : null;
        initializer(type, node.getValue());
        if (node.getOperator() == TokenType.ASSIGN) {
            var problem = types().assignmentProblem(node.getTarget(), node.getValue());
            if (problem != null) addError(node, INCOMPATIBLE_TYPE, problem);
        }
        return null;
    }

    @Override
    public Void visitTernaryExpression(TernaryExpression node) {
        node.getCondition().accept(this);
        node.getTrueExpression().accept(this);
        node.getFalseExpression().accept(this);
        return null;
    }

    @Override
    public Void visitNewObjectExpression(NewObjectExpression node) {
        if (!catchesLookupFailure) checkType(node.getType());
        node.getArguments().forEach(arg -> arg.accept(this));
        var problem = types().constructorProblem(node);
        if (problem != null) addError(node, INCOMPATIBLE_TYPE, problem);
        var body = node.getAnonymousClassBody();
        if (body != null) {
            var previous = currentClass;
            var info = new TypeInfo(node.getType().getName() + "$anonymous", null, previous);
            info.members(body.stream().filter(FieldDeclaration.class::isInstance).map(FieldDeclaration.class::cast).collect(Collectors.toList()),
                    body.stream().filter(MethodDeclaration.class::isInstance).map(MethodDeclaration.class::cast).collect(Collectors.toList()));
            var parent = scriptType(node.getType().getName());
            if (parent != null) info.parents.add(parent);
            currentClass = info;
            body.forEach(member -> member.accept(this));
            currentClass = previous;
        }
        return null;
    }

    @Override
    public Void visitClassLiteralExpression(ClassLiteralExpression node) {
        checkType(node.getType());
        return null;
    }

    @Override
    public Void visitInstanceOfExpression(InstanceOfExpression node) {
        node.getExpression().accept(this);
        Type type = node.getType();
        if (type != null && !type.isArray() && primitive(type.getName())) {
            addError(node, INCOMPATIBLE_TYPE, "'instanceof' is not allowed with a primitive type");
        } else {
            checkType(type);
            if (type != null && !type.getTypeArguments().isEmpty())
                addError(node, INCOMPATIBLE_TYPE, "'instanceof' is not allowed with a parameterized type");
        }
        if (node.getPatternVariable() != null) {
            definedVariables.put(node.getPatternVariable(), type);
        }
        return null;
    }

    @Override
    public Void visitNewArrayExpression(NewArrayExpression node) {
        checkType(node.getElementType());
        Type element = node.getElementType();
        if (element != null && (!element.getTypeArguments().isEmpty() || typeParameters.contains(element.getName())))
            addError(node, INCOMPATIBLE_TYPE, "Generic array creation is not allowed");
        for (Expression dim : node.getDimensions()) {
            if (dim != null) dim.accept(this);
        }
        if (node.getInitializer() != null) {
            node.getInitializer().accept(this);
        }
        return null;
    }

    @Override
    public Void visitArrayAccessExpression(ArrayAccessExpression node) {
        node.getArray().accept(this);
        node.getIndex().accept(this);
        return null;
    }

    @Override
    public Void visitCastExpression(CastExpression node) {
        node.getExpression().accept(this);
        return null;
    }

    @Override
    public Void visitLambdaExpression(LambdaExpression node) {
        var previousVars = scope();

        for (LambdaExpression.LambdaParameter param : node.getParameters()) {
            definedVariables.put(param.getName(), param.getType());
        }

        if (node.getBody() != null) {
            node.getBody().accept(this);
        }

        restoreScope(previousVars);

        return null;
    }

    @Override
    public Void visitMethodReferenceExpression(MethodReferenceExpression node) {
        if (node.getTarget() != null) node.getTarget().accept(this);
        return null;
    }

    @Override
    public Void visitParenthesizedExpression(ParenthesizedExpression node) {
        node.getExpression().accept(this);
        return null;
    }

    @Override
    public Void visitIfStatement(IfStatement node) {
        var before = scope();
        node.getCondition().accept(this);
        node.getThenStatement().accept(this);
        restoreScope(before);
        if (node.getElseStatement() != null) {
            node.getElseStatement().accept(this);
            restoreScope(before);
        }
        return null;
    }

    @Override
    public Void visitWhileStatement(WhileStatement node) {
        var before = scope();
        node.getCondition().accept(this);
        node.getBody().accept(this);
        restoreScope(before);
        return null;
    }

    @Override
    public Void visitDoStatement(DoStatement node) {
        node.getBody().accept(this);
        node.getCondition().accept(this);
        return null;
    }

    @Override
    public Void visitForStatement(ForStatement node) {
        var previousVars = scope();

        for (Statement init : node.getInits()) {
            init.accept(this);
        }
        if (node.getCondition() != null) {
            node.getCondition().accept(this);
        }
        for (Expression update : node.getUpdates()) {
            update.accept(this);
        }
        node.getBody().accept(this);

        restoreScope(previousVars);

        return null;
    }

    @Override
    public Void visitForEachStatement(ForEachStatement node) {
        var previousVars = scope();

        node.getIterable().accept(this);
        if (node.getVariable() != null) {
            checkType(node.getVariable().getType());
            for (LocalVariableDeclaration.VariableDeclarator declarator : node.getVariable().getDeclarators()) {
                var declared = node.getVariable().getType();
                if ("var".equals(declared.getName())) declared = types().element(node.getIterable());
                define(declarator.getName(),declared,declarator.getToken());
            }
        }
        node.getBody().accept(this);

        restoreScope(previousVars);

        return null;
    }

    @Override
    public Void visitSwitchStatement(SwitchStatement node) {
        node.getExpression().accept(this);
        var previousEnum = switchEnum;
        switchEnum = enumSelector(node.getExpression());
        var scope = scope();
        // Arrow cases have their own scope; colon cases may fall through and therefore
        // share variables with the following case groups (Java scoping).
        boolean arrowForm = false;
        for (SwitchStatement.SwitchCase switchCase : node.getCases()) {
            if (switchCase.isArrow()) {
                arrowForm = true;
                break;
            }
        }
        try {
            for (SwitchStatement.SwitchCase switchCase : node.getCases()) {
                if (switchCase.getLabel() != null) {
                    switchCase.getLabel().accept(this);
                }
                for (Statement stmt : switchCase.getStatements()) {
                    stmt.accept(this);
                }
                if (arrowForm) {
                    restoreScope(scope);
                }
            }
        } finally {
            switchEnum = previousEnum;
            restoreScope(scope);
        }
        return null;
    }

    private Scope scope() {
        return new Scope(new HashMap<>(definedVariables), new HashMap<>(localTypes));
    }

    private void restoreScope(Scope snapshot) {
        definedVariables.clear();
        definedVariables.putAll(snapshot.variables);
        if (!localTypes.equals(snapshot.types)) resolver = null;
        localTypes.clear();
        localTypes.putAll(snapshot.types);
    }

    private TypeInfo enumSelector(Expression selector) {
        if (selector instanceof IdentifierExpression id) {
            Type type = definedVariables.get(id.getName());
            if (type != null) return scriptType(type.getName());
        } else if (selector instanceof FieldAccessExpression access) {
            String owner = dottedName(access.getTarget());
            if (owner != null) return scriptType(owner);
        }
        return null;
    }

    @Override
    public Void visitSwitchExpression(SwitchExpression node) {
        node.getSelector().accept(this);
        var previousEnum = switchEnum;
        switchEnum = enumSelector(node.getSelector());
        var scope = scope();
        try {
            for (SwitchExpression.SwitchCase switchCase : node.getCases()) {
                for (CaseLabel label : switchCase.getLabels()) {
                    label.accept(this);
                }
                if (switchCase.getBody() != null) switchCase.getBody().accept(this);
                restoreScope(scope);
            }
        } finally {
            switchEnum = previousEnum;
            restoreScope(scope);
        }
        return null;
    }

    @Override
    public Void visitYieldStatement(YieldStatement node) {
        if (node.getValue() != null) {
            node.getValue().accept(this);
        }
        return null;
    }

    private String dottedName(Expression expression) {
        if (expression instanceof IdentifierExpression id) return id.getName();
        if (expression instanceof FieldAccessExpression access) {
            String base = dottedName(access.getTarget());
            return base == null ? null : base + "." + access.getFieldName();
        }
        return null;
    }

    @Override
    public Void visitCaseLabel(CaseLabel node) {
        for (Expression value : node.getValues()) {
            if (value instanceof IdentifierExpression id) {
                if (switchEnum != null && switchEnum.isEnumConstant(id.getName())) continue;
                if (switchEnum == null && classes.values().stream().anyMatch(type -> type.isEnumConstant(id.getName()))) continue;
            }
            value.accept(this);
        }
        // Java 21 patterns: their variables are visible in the guard and body.
        for (Pattern pattern : node.getPatterns()) {
            definePatternVariables(pattern);
        }
        if (node.getGuard() != null) {
            node.getGuard().accept(this);
        }
        return null;
    }

    private void definePatternVariables(Pattern pattern) {
        if (pattern.isRecordPattern()) {
            for (Pattern component : pattern.getComponents()) {
                definePatternVariables(component);
            }
        } else if (pattern.getVariableName() != null) {
            definedVariables.put(pattern.getVariableName(), pattern.getType());
        }
    }

    @Override
    public Void visitReturnStatement(ReturnStatement node) {
        if (node.getExpression() != null) {
            node.getExpression().accept(this);
            var problem = types().assignmentProblem(currentReturnType, node.getExpression());
            if (problem != null) addError(node.getExpression(), INCOMPATIBLE_TYPE, problem);
        }
        return null;
    }

    @Override
    public Void visitThrowStatement(ThrowStatement node) {
        node.getExpression().accept(this);
        return null;
    }

    @Override
    public Void visitTryStatement(TryStatement node) {
        var previous = scope();
        for (var resource : node.getResources()) {
            checkType(resource.getType());
            resource.getExpression().accept(this);
            if (resource.getName() != null) {
                var declared = resource.getType();
                // `try (var r = ...)` infers the resource type like a local `var`.
                if (declared != null && "var".equals(declared.getName()) && resource.getExpression() != null) {
                    var inferred = types().inferred(resource.getExpression());
                    if (inferred != null) declared = inferred;
                }
                definedVariables.put(resource.getName(), declared);
            }
        }
        // Scripts can intentionally probe construction and overload resolution in a try block.
        boolean previousCatch = catchesLookupFailure;
        catchesLookupFailure |= node.getCatchClauses().stream().flatMap(clause -> clause.getExceptionTypes().stream())
                .map(type -> hostType(type.getName()))
                .anyMatch(type -> type != null && type.isAssignableFrom(RuntimeException.class));
        node.getTryBlock().accept(this);
        catchesLookupFailure = previousCatch;
        restoreScope(previous);
        for (CatchClause clause : node.getCatchClauses()) {
            clause.accept(this);
        }
        if (node.getFinallyBlock() != null) {
            node.getFinallyBlock().accept(this);
        }
        return null;
    }

    @Override
    public Void visitCatchClause(CatchClause node) {
        var previousVars = scope();
        definedVariables.put(node.getExceptionName(), node.getExceptionTypes().get(0));
        node.getBody().accept(this);
        restoreScope(previousVars);
        return null;
    }

    @Override
    public Void visitSynchronizedStatement(SynchronizedStatement node) {
        node.getLock().accept(this);
        node.getBody().accept(this);
        return null;
    }

    @Override
    public Void visitAssertStatement(AssertStatement node) {
        node.getCondition().accept(this);
        if (node.getMessage() != null) {
            node.getMessage().accept(this);
        }
        return null;
    }

    @Override
    public Void visitExpressionStatement(ExpressionStatement node) {
        node.getExpression().accept(this);
        return null;
    }

    @Override
    public Void visitArrayInitializerExpression(ArrayInitializerExpression node) {
        for (Expression elem : node.getElements()) {
            elem.accept(this);
        }
        return null;
    }
}
