package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.interpreter.evaluator.SwitchMatcher;
import cn.langlang.javanter.runtime.exception.*;
import java.util.Objects;

/** Stateless statement dispatch. Environments and control transfers belong to a single invocation. */
public final class StatementExecutor extends AbstractASTVisitor<Object> {
    private final Interpreter engine;
    private final SwitchMatcher switches;
    private final Loops loops;
    private final TryBlocks exceptions;

    public StatementExecutor(Interpreter engine, SwitchMatcher switches) {
        this.engine = engine;
        this.switches = switches;
        loops = new Loops(engine);
        exceptions = new TryBlocks(engine);
    }

    @Override
    public Object visitInitializerBlock(InitializerBlock node) {
        return node.getBody() == null ? null : engine.executeStatement(node.getBody());
    }

    @Override
    public Object visitBlockStatement(BlockStatement node) {
        return engine.inScope(engine.getCurrentEnv().push(), () -> {
            node.getStatements().forEach(engine::executeStatement);
            return null;
        });
    }

    @Override
    public Object visitIfStatement(IfStatement node) {
        var branch = engine.toBoolean(engine.evaluateExpression(node.getCondition()))
                ? node.getThenStatement() : node.getElseStatement();
        return branch == null ? null : engine.executeStatement(branch);
    }

    @Override public Object visitEmptyStatement(EmptyStatement node) { return null; }
    @Override public Object visitWhileStatement(WhileStatement node) { return loops.run(node, null); }
    @Override public Object visitDoStatement(DoStatement node) { return loops.run(node, null); }
    @Override public Object visitForStatement(ForStatement node) { return loops.run(node, null); }
    @Override public Object visitForEachStatement(ForEachStatement node) { return loops.run(node, null); }
    @Override public Object visitSwitchStatement(SwitchStatement node) { return switches.execute(node); }
    @Override public Object visitTryStatement(TryStatement node) { return exceptions.execute(node); }
    @Override public Object visitBreakStatement(BreakStatement node) { throw new BreakException(node.getLabel()); }
    @Override public Object visitContinueStatement(ContinueStatement node) { throw new ContinueException(node.getLabel()); }

    @Override
    public Object visitLabelStatement(LabelStatement node) {
        try {
            return loops.run(node.getStatement(), node.getLabel());
        } catch (BreakException jump) {
            if (!node.getLabel().equals(jump.getLabel())) throw jump;
            return null;
        }
    }

    @Override
    public Object visitReturnStatement(ReturnStatement node) {
        throw new ReturnException(node.getExpression() == null ? null : engine.evaluateExpression(node.getExpression()));
    }

    @Override
    public Object visitYieldStatement(YieldStatement node) {
        throw new YieldException(engine.evaluateExpression(node.getValue()));
    }

    @Override
    public Object visitThrowStatement(ThrowStatement node) {
        Object value = engine.evaluateExpression(node.getExpression());
        if (value == null) throw new NullPointerException("Cannot throw null");
        if (value instanceof Throwable failure) throw engine.createException(failure.getMessage(), failure);
        throw engine.createException("Thrown object is not a Throwable");
    }

    @Override
    public Object visitSynchronizedStatement(SynchronizedStatement node) {
        Object lock = Objects.requireNonNull(engine.evaluateExpression(node.getLock()), "Cannot synchronize on null");
        synchronized (lock) {
            return engine.executeStatement(node.getBody());
        }
    }

    @Override
    public Object visitAssertStatement(AssertStatement node) {
        if (!engine.toBoolean(engine.evaluateExpression(node.getCondition()))) {
            if (node.getMessage() == null) throw new AssertionError();
            throw new AssertionError(engine.evaluateExpression(node.getMessage()));
        }
        return null;
    }

    @Override
    public Object visitExpressionStatement(ExpressionStatement node) {
        return engine.evaluateExpression(node.getExpression());
    }

    @Override
    public Object visitLocalClassDeclarationStatement(LocalClassDeclarationStatement node) {
        engine.declareLocal(node.getTypeDeclaration());
        return null;
    }

    @Override
    public Object visitLocalVariableDeclaration(LocalVariableDeclaration node) {
        var type = node.getType();
        for (var variable : node.getDeclarators()) {
            Object value = variable.getInitializer() == null ? null : engine.evaluateExpression(variable.getInitializer());
            boolean readOnly = (node.getModifiers() & Modifier.FINAL) != 0 && variable.getInitializer() != null;
            engine.getCurrentEnv().defineVariable(variable.getName(), ValueConversions.initialValue(type, value),
                    type == null || type.isArray() ? null : type.getName(), readOnly);
        }
        return null;
    }
}
