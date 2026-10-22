package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.ClassLoading;
import java.util.*;

/**
 * Static analyzer (linter) for Java code.
 *
 * <p>This class performs static analysis on Java source code represented as an AST
 * without executing it. It detects common programming errors such as:</p>
 * <ul>
 *   <li>Unresolved symbol references</li>
 *   <li>Access to non-static members from static context</li>
 *   <li>Invalid use of {@code this} and {@code super} keywords</li>
 *   <li>Calling non-static methods from static context</li>
 *   <li>Accessing non-static fields from static context</li>
 * </ul>
 *
 * <p>Analysis is performed in two passes:</p>
 * <ol>
 *   <li><b>First pass</b> - Collects all type declarations (classes, interfaces, enums)
 *       and builds a symbol table</li>
 *   <li><b>Second pass</b> - Visits each node and validates usage against the symbol table</li>
 * </ol>
 *
 * <p>Error reporting:</p>
 * <ul>
 *   <li>Errors halt execution and must be fixed before running</li>
 *   <li>Warnings are informational but don't prevent execution</li>
 *   <li>Both include file location, class, and method context</li>
 * </ul>
 *
 * @see AnalysisResult
 * @author Javanter Development Team
 */
public class StaticAnalyzer extends AnalyzerState {

    public AnalysisResult analyze(CompilationUnit unit) {
        errors.clear();
        warnings.clear();
        definedVariables.clear();
        classes.clear();
        importedClasses.clear();

        firstPass(unit);
        unit.accept(this);

        return new AnalysisResult(errors, warnings);
    }
    @Override
    public Void visitCompilationUnit(CompilationUnit node) {
        for (ImportDeclaration imp : node.getImports()) {
            imp.accept(this);
        }

        for (TypeDeclaration type : node.getTypeDeclarations()) {
            type.accept(this);
        }

        return null;
    }

    @Override
    public Void visitImportDeclaration(ImportDeclaration node) {
        String importName = node.getName();
        if (node.isStatic()) {
            if (node.isAsterisk()) {
                staticWildcardImport = true;
            } else {
                int lastDot = importName.lastIndexOf('.');
                if (lastDot > 0) {
                    staticImportedNames.add(importName.substring(lastDot + 1));
                }
            }
            return null;
        }
        if (!node.isAsterisk()) {
            int lastDot = importName.lastIndexOf('.');
            if (lastDot > 0) {
                String simpleName = importName.substring(lastDot + 1);
                importedClasses.add(simpleName);
            }
        }
        return null;
    }

    @Override
    public Void visitClassDeclaration(ClassDeclaration node) {
        ScriptClassInfo previousClass = currentClass;
        currentClass = classes.get(node.getName());

        for (FieldDeclaration field : node.getFields()) {
            field.accept(this);
        }

        for (MethodDeclaration method : node.getMethods()) {
            method.accept(this);
        }

        for (ConstructorDeclaration constructor : node.getConstructors()) {
            constructor.accept(this);
        }

        for (InitializerBlock init : node.getInitializers()) {
            init.accept(this);
        }

        currentClass = previousClass;
        return null;
    }

    @Override
    public Void visitInterfaceDeclaration(InterfaceDeclaration node) {
        ScriptClassInfo previousClass = currentClass;
        currentClass = classes.get(node.getName());

        for (MethodDeclaration method : node.getMethods()) {
            method.accept(this);
        }

        currentClass = previousClass;
        return null;
    }

    @Override
    public Void visitEnumDeclaration(EnumDeclaration node) {
        ScriptClassInfo previousClass = currentClass;
        currentClass = classes.get(node.getName());

        for (EnumConstant constant : node.getConstants()) {
            definedVariables.add(constant.getName());
            if (constant.getAnonymousClass() != null) {
                for (MethodDeclaration method : constant.getAnonymousClass().getMethods()) {
                    method.accept(this);
                }
            }
        }

        for (FieldDeclaration field : node.getFields()) {
            field.accept(this);
        }

        for (MethodDeclaration method : node.getMethods()) {
            method.accept(this);
        }

        for (ConstructorDeclaration constructor : node.getConstructors()) {
            constructor.accept(this);
        }

        currentClass = previousClass;
        return null;
    }

    @Override
    public Void visitRecordDeclaration(RecordDeclaration node) {
        ScriptClassInfo previousClass = currentClass;
        currentClass = classes.get(node.getName());

        for (RecordDeclaration.RecordComponent component : node.getComponents()) {
            definedVariables.add(component.getName());
        }

        for (MethodDeclaration method : node.getMethods()) {
            method.accept(this);
        }

        for (TypeDeclaration nested : node.getNestedTypes()) {
            nested.accept(this);
        }

        currentClass = previousClass;
        return null;
    }

    @Override
    public Void visitEnumConstant(EnumConstant node) {
        return null;
    }

    @Override
    public Void visitMethodDeclaration(MethodDeclaration node) {
        MethodInfo previousMethod = currentMethod;
        boolean previousStaticContext = inStaticContext;

        currentMethod = currentClass != null ? currentClass.getMethod(node.getName()) : null;
        inStaticContext = (node.getModifiers() & Modifier.STATIC) != 0;

        Set<String> previousVars = new HashSet<>(definedVariables);

        for (ParameterDeclaration param : node.getParameters()) {
            definedVariables.add(param.getName());
        }

        if (node.getBody() != null) {
            node.getBody().accept(this);
        }

        definedVariables.clear();
        definedVariables.addAll(previousVars);

        currentMethod = previousMethod;
        inStaticContext = previousStaticContext;

        return null;
    }

    @Override
    public Void visitConstructorDeclaration(ConstructorDeclaration node) {
        MethodInfo previousMethod = currentMethod;
        boolean previousStaticContext = inStaticContext;

        currentMethod = currentClass != null ? currentClass.getMethod(node.getName()) : null;
        inStaticContext = false;

        Set<String> previousVars = new HashSet<>(definedVariables);

        for (ParameterDeclaration param : node.getParameters()) {
            definedVariables.add(param.getName());
        }

        if (node.getBody() != null) {
            node.getBody().accept(this);
        }

        definedVariables.clear();
        definedVariables.addAll(previousVars);

        currentMethod = previousMethod;
        inStaticContext = previousStaticContext;

        return null;
    }

    @Override
    public Void visitInitializerBlock(InitializerBlock node) {
        boolean previousStaticContext = inStaticContext;
        inStaticContext = node.isStatic();

        if (node.getBody() != null) {
            node.getBody().accept(this);
        }

        inStaticContext = previousStaticContext;
        return null;
    }

    @Override
    public Void visitLocalVariableDeclaration(LocalVariableDeclaration node) {
        for (LocalVariableDeclaration.VariableDeclarator declarator : node.getDeclarators()) {
            definedVariables.add(declarator.getName());
            if (declarator.getInitializer() != null) {
                declarator.getInitializer().accept(this);
            }
        }

        if (node.getType() != null && "var".equals(node.getType().getName())) {
            for (LocalVariableDeclaration.VariableDeclarator declarator : node.getDeclarators()) {
                if (declarator.getInitializer() == null) {
                    addError(node, "Variable declared with 'var' must have an initializer");
                }
            }
        }
        return null;
    }

    @Override
    public Void visitBlockStatement(BlockStatement node) {
        for (ASTNode stmt : node.getStatements()) {
            stmt.accept(this);
        }
        return null;
    }

    @Override
    public Void visitIdentifierExpression(IdentifierExpression node) {
        String name = node.getName();

        if (inStaticContext && currentClass != null) {
            FieldInfo field = currentClass.getField(name);
            if (field != null && !field.isStatic()) {
                addError(node, "Cannot access non-static field '" + name + "' from static context");
            }
        }

        if (!isDefined(name)) {
            addError(node, "Cannot resolve symbol '" + name + "'");
        }

        return null;
    }

    @Override
    public Void visitThisExpression(ThisExpression node) {
        if (inStaticContext) {
            addError(node, "Cannot use 'this' in static context");
        }
        return null;
    }

    @Override
    public Void visitSuperExpression(SuperExpression node) {
        if (inStaticContext) {
            addError(node, "Cannot use 'super' in static context");
        }
        return null;
    }

    @Override
    public Void visitFieldAccessExpression(FieldAccessExpression node) {
        // `java.util.Arrays.asList(...)`: the left-most identifier is a package name,
        // not a variable; resolve the whole dotted chain like the runtime does.
        String dotted = dottedName(node);
        if (dotted != null && ClassLoading.loadClassOrNull(dotted) != null) {
            return null;
        }
        node.getTarget().accept(this);

        if (node.getTarget() instanceof IdentifierExpression) {
            String targetName = ((IdentifierExpression) node.getTarget()).getName();

            if (classes.containsKey(targetName)) {
                ScriptClassInfo targetClass = classes.get(targetName);
                FieldInfo field = targetClass.getField(node.getFieldName());

                if (field != null && !field.isStatic()) {
                    addError(node, "Cannot access non-static field '" + node.getFieldName() +
                        "' from class '" + targetName + "'");
                }
            }
        }

        return null;
    }

    @Override
    public Void visitMethodInvocationExpression(MethodInvocationExpression node) {
        if (node.getTarget() != null) {
            node.getTarget().accept(this);

            if (node.getTarget() instanceof IdentifierExpression) {
                String targetName = ((IdentifierExpression) node.getTarget()).getName();

                if (classes.containsKey(targetName)) {
                    ScriptClassInfo targetClass = classes.get(targetName);
                    MethodInfo method = targetClass.getMethod(node.getMethodName());

                    if (method != null && !method.isStatic()) {
                        addError(node, "Cannot call non-static method '" + node.getMethodName() +
                            "' from class '" + targetName + "'");
                    }
                }
            }
        } else {
            checkUnqualifiedMethodCall(node);
            if (inStaticContext && currentClass != null) {
                MethodInfo method = currentClass.getMethod(node.getMethodName());
                if (method != null && !method.isStatic()) {
                    addError(node, "Cannot call non-static method '" + node.getMethodName() +
                        "' from static context");
                }
            }
        }

        for (Expression arg : node.getArguments()) {
            arg.accept(this);
        }

        return null;
    }

    @Override
    public Void visitBinaryExpression(BinaryExpression node) {
        node.getLeft().accept(this);
        node.getRight().accept(this);
        return null;
    }

    @Override
    public Void visitUnaryExpression(UnaryExpression node) {
        node.getOperand().accept(this);
        return null;
    }

    @Override
    public Void visitAssignmentExpression(AssignmentExpression node) {
        node.getTarget().accept(this);
        node.getValue().accept(this);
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
        checkTypeResolvable(node.getType(), node);
        for (Expression arg : node.getArguments()) {
            arg.accept(this);
        }
        return null;
    }

    @Override
    public Void visitClassLiteralExpression(
            cn.langlang.javanter.ast.expression.ClassLiteralExpression node) {
        Type type = node.getType();
        if (type != null && type.getArrayDimensions() > 0) {
            if (!isPrimitiveTypeName(type.getName()) && !isTypeResolvable(type.getName())) {
                addError(node, "Cannot resolve type '" + type.getName() + "[]'");
            }
            return null;
        }
        if (type == null || isPrimitiveTypeName(type.getName())) {
            return null;
        }
        if (!isTypeResolvable(type.getName())) {
            addError(node, "Cannot resolve type '" + type.getName() + "'");
        }
        return null;
    }

    @Override
    public Void visitInstanceOfExpression(InstanceOfExpression node) {
        node.getExpression().accept(this);
        Type type = node.getType();
        if (type != null) {
            if (type.getArrayDimensions() > 0) {
                if (!isPrimitiveTypeName(type.getName()) && !isTypeResolvable(type.getName())) {
                    addError(node, "Cannot resolve type '" + type.getName() + "[]'");
                }
            } else if (isPrimitiveTypeName(type.getName())) {
                addError(node, "'instanceof' is not allowed with a primitive type");
            } else if (!isTypeResolvable(type.getName())) {
                addError(node, "Cannot resolve type '" + type.getName() + "'");
            }
        }
        if (node.getPatternVariable() != null) {
            definedVariables.add(node.getPatternVariable());
        }
        return null;
    }

    @Override
    public Void visitNewArrayExpression(NewArrayExpression node) {
        for (Expression dim : node.getDimensions()) {
            dim.accept(this);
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
        Set<String> previousVars = new HashSet<>(definedVariables);

        for (LambdaExpression.LambdaParameter param : node.getParameters()) {
            definedVariables.add(param.getName());
        }

        if (node.getBody() != null) {
            node.getBody().accept(this);
        }

        definedVariables.clear();
        definedVariables.addAll(previousVars);

        return null;
    }

    @Override
    public Void visitMethodReferenceExpression(MethodReferenceExpression node) {
        return null;
    }

    @Override
    public Void visitParenthesizedExpression(ParenthesizedExpression node) {
        node.getExpression().accept(this);
        return null;
    }

    @Override
    public Void visitIfStatement(IfStatement node) {
        node.getCondition().accept(this);
        node.getThenStatement().accept(this);
        if (node.getElseStatement() != null) {
            node.getElseStatement().accept(this);
        }
        return null;
    }

    @Override
    public Void visitWhileStatement(WhileStatement node) {
        node.getCondition().accept(this);
        node.getBody().accept(this);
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
        Set<String> previousVars = new HashSet<>(definedVariables);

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

        definedVariables.clear();
        definedVariables.addAll(previousVars);

        return null;
    }

    @Override
    public Void visitForEachStatement(ForEachStatement node) {
        Set<String> previousVars = new HashSet<>(definedVariables);

        if (node.getVariable() != null) {
            for (LocalVariableDeclaration.VariableDeclarator declarator : node.getVariable().getDeclarators()) {
                definedVariables.add(declarator.getName());
            }
        }
        node.getIterable().accept(this);
        node.getBody().accept(this);

        definedVariables.clear();
        definedVariables.addAll(previousVars);

        return null;
    }

    @Override
    public Void visitSwitchStatement(SwitchStatement node) {
        node.getExpression().accept(this);
        Set<String> scope = new HashSet<>(definedVariables);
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
            restoreScope(scope);
        }
        return null;
    }

    private void restoreScope(Set<String> snapshot) {
        definedVariables.clear();
        definedVariables.addAll(snapshot);
    }

    @Override
    public Void visitSwitchExpression(SwitchExpression node) {
        node.getSelector().accept(this);
        Set<String> scope = new HashSet<>(definedVariables);
        try {
            for (SwitchExpression.SwitchCase switchCase : node.getCases()) {
                for (CaseLabel label : switchCase.getLabels()) {
                    label.accept(this);
                }
                if (switchCase.isArrow() && switchCase.getBody() instanceof Expression) {
                    ((Expression) switchCase.getBody()).accept(this);
                } else if (switchCase.getBody() instanceof BlockStatement) {
                    ((BlockStatement) switchCase.getBody()).accept(this);
                } else if (switchCase.getBody() instanceof Statement) {
                    ((Statement) switchCase.getBody()).accept(this);
                }
                restoreScope(scope);
            }
        } finally {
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

    private String dottedName(cn.langlang.javanter.ast.expression.Expression expression) {
        if (expression instanceof cn.langlang.javanter.ast.expression.IdentifierExpression) {
            return ((cn.langlang.javanter.ast.expression.IdentifierExpression) expression).getName();
        }
        if (expression instanceof cn.langlang.javanter.ast.expression.FieldAccessExpression) {
            cn.langlang.javanter.ast.expression.FieldAccessExpression access =
                    (cn.langlang.javanter.ast.expression.FieldAccessExpression) expression;
            String base = dottedName(access.getTarget());
            return base == null ? null : base + "." + access.getFieldName();
        }
        return null;
    }

    @Override
    public Void visitCaseLabel(CaseLabel node) {
        for (Expression value : node.getValues()) {
            value.accept(this);
        }
        // Java 21 patterns: their variables are visible in the guard and body.
        for (cn.langlang.javanter.ast.misc.Pattern pattern : node.getPatterns()) {
            definePatternVariables(pattern);
        }
        if (node.getGuard() != null) {
            node.getGuard().accept(this);
        }
        return null;
    }

    private void definePatternVariables(cn.langlang.javanter.ast.misc.Pattern pattern) {
        if (pattern.isRecordPattern()) {
            for (cn.langlang.javanter.ast.misc.Pattern component : pattern.getComponents()) {
                definePatternVariables(component);
            }
        } else if (pattern.getVariableName() != null) {
            definedVariables.add(pattern.getVariableName());
        }
    }

    @Override
    public Void visitReturnStatement(ReturnStatement node) {
        if (node.getExpression() != null) {
            node.getExpression().accept(this);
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
        node.getTryBlock().accept(this);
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
        Set<String> previousVars = new HashSet<>(definedVariables);
        definedVariables.add(node.getExceptionName());
        node.getBody().accept(this);
        definedVariables.clear();
        definedVariables.addAll(previousVars);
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

    /**
     * Represents a static analysis error that prevents code execution.
     *
     * <p>Errors include information about location and context to help
     * developers quickly identify and fix issues.</p>
     */
    public static class AnalysisResult {
        private final List<LintError> errors;
        private final List<LintWarning> warnings;

        public AnalysisResult(List<LintError> errors, List<LintWarning> warnings) {
            this.errors = errors;
            this.warnings = warnings;
        }

        public List<LintError> getErrors() { return errors; }
        public List<LintWarning> getWarnings() { return warnings; }
        public boolean hasErrors() { return !errors.isEmpty(); }
        public boolean hasWarnings() { return !warnings.isEmpty(); }

        public void printReport() {
            for (LintError error : errors) {
                System.err.println(error);
            }
            for (LintWarning warning : warnings) {
                System.out.println(warning);
            }
            if (!errors.isEmpty()) {
                System.err.println(errors.size() + " error(s), " + warnings.size() + " warning(s)");
            } else if (!warnings.isEmpty()) {
                System.out.println(warnings.size() + " warning(s)");
            }
        }
    }


}
