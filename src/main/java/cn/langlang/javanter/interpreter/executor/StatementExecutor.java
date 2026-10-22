package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.statement.LocalVariableDeclaration;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.misc.CatchClause;
import cn.langlang.javanter.ast.misc.CaseLabel;
import cn.langlang.javanter.ast.misc.EnumConstant;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.exception.*;
import cn.langlang.javanter.runtime.ExceptionMatcher;
import cn.langlang.javanter.runtime.TypeConstants;
import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.interpreter.ValueConversions;
import cn.langlang.javanter.interpreter.evaluator.SwitchMatcher;
import java.util.*;

public class StatementExecutor extends AbstractASTVisitor<Object> {
    private final Interpreter interpreter;
    /**
     * Per-thread execution state: the interpreter shares one StatementExecutor across
     * script threads, so loop labels and the "inside switch expression" depth must not
     * be plain fields (thread A used to consume thread B's label, which made
     * `continue outer;` escape as an uncaught ContinueException).
     */
    private final ThreadLocal<Integer> switchExpressionDepth = ThreadLocal.withInitial(() -> 0);
    /** Label of the loop that is about to be executed, consumed by the loop visitor. */
    private final ThreadLocal<String> pendingLoopLabel = new ThreadLocal<>();
    /** Label of the for-each loop currently executing (used by its body helper). */
    private final ThreadLocal<String> activeForEachLabel = new ThreadLocal<>();

    public StatementExecutor(Interpreter interpreter) {
        this.interpreter = interpreter;
    }

    /** Nested switch expressions keep the depth positive until the outermost ends. */
    public void setInSwitchExpression(boolean inSwitchExpression) {
        int depth = switchExpressionDepth.get();
        switchExpressionDepth.set(inSwitchExpression ? depth + 1 : Math.max(0, depth - 1));
    }

    public boolean isInSwitchExpression() { return switchExpressionDepth.get() > 0; }

    /** Consumes the label of the loop that is being entered (null for unlabeled). */
    private String consumeLoopLabel() {
        String label = pendingLoopLabel.get();
        pendingLoopLabel.set(null);
        return label;
    }

    /** Unlabeled jumps always target the innermost loop; labeled ones only a match. */
    private static boolean targetsThisLoop(String thrownLabel, String loopLabel) {
        return thrownLabel == null || thrownLabel.equals(loopLabel);
    }

    /** Executes an initializer block body ({@code static { ... }} / instance block). */
    @Override
    public Object visitInitializerBlock(InitializerBlock node) {
        // Without this override the AbstractASTVisitor no-op silently skipped every
        // static/instance initializer block.
        return node.getBody() != null ? node.getBody().accept(this) : null;
    }

    @Override
    public Object visitBlockStatement(BlockStatement node) {
        Environment previous = interpreter.getCurrentEnv();
        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());

        try {
            for (Statement stmt : node.getStatements()) {
                stmt.accept(this);
            }
        } finally {
            interpreter.setCurrentEnv(previous);
        }

        return null;
    }

    @Override
    public Object visitIfStatement(IfStatement node) {
        Object condition = node.getCondition().accept(interpreter.getExpressionEvaluator());

        if (interpreter.toBoolean(condition)) {
            return node.getThenStatement().accept(this);
        } else if (node.getElseStatement() != null) {
            return node.getElseStatement().accept(this);
        }

        return null;
    }

    @Override
    public Object visitWhileStatement(WhileStatement node) {
        String label = consumeLoopLabel();
        while (interpreter.toBoolean(node.getCondition().accept(interpreter.getExpressionEvaluator()))) {
            try {
                node.getBody().accept(this);
            } catch (BreakException e) {
                if (targetsThisLoop(e.getLabel(), label)) break;
                throw e;
            } catch (ContinueException e) {
                if (targetsThisLoop(e.getLabel(), label)) continue;
                throw e;
            }
        }
        return null;
    }

    @Override
    public Object visitDoStatement(DoStatement node) {
        String label = consumeLoopLabel();
        do {
            try {
                node.getBody().accept(this);
            } catch (BreakException e) {
                if (targetsThisLoop(e.getLabel(), label)) break;
                throw e;
            } catch (ContinueException e) {
                if (targetsThisLoop(e.getLabel(), label)) continue;
                throw e;
            }
        } while (interpreter.toBoolean(node.getCondition().accept(interpreter.getExpressionEvaluator())));
        return null;
    }

    @Override
    public Object visitForStatement(ForStatement node) {
        String label = consumeLoopLabel();
        Environment previous = interpreter.getCurrentEnv();
        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());

        try {
            for (Statement init : node.getInits()) {
                init.accept(this);
            }

            while (node.getCondition() == null || interpreter.toBoolean(node.getCondition().accept(interpreter.getExpressionEvaluator()))) {
                try {
                    node.getBody().accept(this);
                } catch (BreakException e) {
                    if (targetsThisLoop(e.getLabel(), label)) break;
                    throw e;
                } catch (ContinueException e) {
                    if (targetsThisLoop(e.getLabel(), label)) {
                        for (Expression update : node.getUpdates()) {
                            update.accept(interpreter.getExpressionEvaluator());
                        }
                        continue;
                    }
                    throw e;
                }

                for (Expression update : node.getUpdates()) {
                    update.accept(interpreter.getExpressionEvaluator());
                }
            }
        } finally {
            interpreter.setCurrentEnv(previous);
        }

        return null;
    }

    @Override
    public Object visitForEachStatement(ForEachStatement node) {
        String label = consumeLoopLabel();
        Object iterable = node.getIterable().accept(interpreter.getExpressionEvaluator());

        String previousLabel = activeForEachLabel.get();
        activeForEachLabel.set(label);
        try {
            if (iterable instanceof Object[]) {
                executeForEach((Object[]) iterable, node);
            } else if (iterable instanceof int[]) {
                executeForEachPrimitive((int[]) iterable, node);
            } else if (iterable instanceof long[]) {
                executeForEachPrimitive((long[]) iterable, node);
            } else if (iterable instanceof double[]) {
                executeForEachPrimitive((double[]) iterable, node);
            } else if (iterable instanceof float[]) {
                executeForEachPrimitive((float[]) iterable, node);
            } else if (iterable instanceof boolean[]) {
                executeForEachPrimitive((boolean[]) iterable, node);
            } else if (iterable instanceof char[]) {
                executeForEachPrimitive((char[]) iterable, node);
            } else if (iterable instanceof short[]) {
                executeForEachPrimitive((short[]) iterable, node);
            } else if (iterable instanceof byte[]) {
                executeForEachPrimitive((byte[]) iterable, node);
            } else if (iterable instanceof Iterable) {
                executeForEach((Iterable<?>) iterable, node);
            } else if (iterable == null) {
                throw new NullPointerException("Cannot iterate over null");
            } else if (iterable instanceof Map) {
                throw new RuntimeException("Cannot iterate over a Map directly; use entrySet(), keySet() or values()");
            } else {
                throw new RuntimeException("Cannot iterate over non-iterable type: "
                        + iterable.getClass().getName());
            }
        } finally {
            activeForEachLabel.set(previousLabel);
        }

        return null;
    }

    private void executeForEach(Object[] array, ForEachStatement node) {
        for (Object element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEach(Iterable<?> iterable, ForEachStatement node) {
        for (Object element : iterable) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(int[] array, ForEachStatement node) {
        for (int element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(long[] array, ForEachStatement node) {
        for (long element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(double[] array, ForEachStatement node) {
        for (double element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(float[] array, ForEachStatement node) {
        for (float element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(boolean[] array, ForEachStatement node) {
        for (boolean element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(char[] array, ForEachStatement node) {
        for (char element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(short[] array, ForEachStatement node) {
        for (short element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private void executeForEachPrimitive(byte[] array, ForEachStatement node) {
        for (byte element : array) {
            if (!executeForEachBody(element, node)) break;
        }
    }

    private boolean executeForEachBody(Object element, ForEachStatement node) {
        Environment previous = interpreter.getCurrentEnv();
        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());

        try {
            LocalVariableDeclaration.VariableDeclarator declarator =
                node.getVariable().getDeclarators().get(0);
            Type elementType = node.getVariable().getType();
            interpreter.getCurrentEnv().defineVariable(declarator.getName(), element,
                    elementType != null ? elementType.getName() : null);

            try {
                node.getBody().accept(this);
                return true;
            } catch (BreakException e) {
                if (targetsThisLoop(e.getLabel(), activeForEachLabel.get())) return false;
                throw e;
            } catch (ContinueException e) {
                if (targetsThisLoop(e.getLabel(), activeForEachLabel.get())) return true;
                throw e;
            }
        } finally {
            interpreter.setCurrentEnv(previous);
        }
    }

    @Override
    public Object visitSwitchStatement(SwitchStatement node) {
        Object value = node.getExpression().accept(interpreter.getExpressionEvaluator());
        SwitchMatcher matcher = newSwitchMatcher();
        List<SwitchStatement.SwitchCase> cases = node.getCases();

        int matchedIndex = -1;
        SwitchMatcher.MatchResult match = null;
        int defaultIndex = -1;

        if (value == null) {
            // JLS 14.11.3: a null selector is only handled by `case null`
            // (or `case null, default`); otherwise a NullPointerException is thrown.
            for (int i = 0; i < cases.size(); i++) {
                CaseLabel label = cases.get(i).getLabel();
                if (label.isDefault()) {
                    if (matcher.nullValueMatches(label)) {
                        matchedIndex = i;
                        break;
                    }
                    continue;
                }
                SwitchMatcher.MatchResult candidate = matcher.match(label, null);
                if (candidate.isMatched()) {
                    matchedIndex = i;
                    match = candidate;
                    break;
                }
            }
            if (matchedIndex < 0) {
                throw new NullPointerException("Cannot switch on a null value");
            }
        } else {
            // Scan non-default labels first; `default` may appear anywhere in the
            // switch and is only used when nothing else matched.
            for (int i = 0; i < cases.size(); i++) {
                CaseLabel label = cases.get(i).getLabel();
                if (label.isDefault()) {
                    if (defaultIndex < 0) {
                        defaultIndex = i;
                    }
                    continue;
                }
                SwitchMatcher.MatchResult candidate = matcher.match(label, value);
                if (candidate.isMatched()) {
                    matchedIndex = i;
                    match = candidate;
                    break;
                }
            }
            if (matchedIndex < 0) {
                matchedIndex = defaultIndex;
            }
        }

        if (matchedIndex < 0) {
            return null;
        }

        // Pattern variables are scoped to the case being executed.
        Environment previous = interpreter.getCurrentEnv();
        Environment scope = previous.push();
        interpreter.setCurrentEnv(scope);
        if (match != null) {
            for (Map.Entry<String, Object> binding : match.getBindings().entrySet()) {
                scope.defineVariable(binding.getKey(), binding.getValue());
            }
        }
        try {
            if (cases.get(matchedIndex).isArrow()) {
                try {
                    for (Statement stmt : cases.get(matchedIndex).getStatements()) {
                        stmt.accept(this);
                    }
                } catch (BreakException e) {
                    // ignore break for arrow syntax
                }
            } else {
                // Colon form falls through to the following case groups.
                for (int i = matchedIndex; i < cases.size(); i++) {
                    try {
                        for (Statement stmt : cases.get(i).getStatements()) {
                            stmt.accept(this);
                        }
                    } catch (BreakException e) {
                        if (e.getLabel() == null) {
                            break;
                        }
                        throw e;
                    }
                }
            }
        } finally {
            interpreter.setCurrentEnv(previous);
        }

        return null;
    }

    /** One matcher per switch execution: immutable and therefore thread-safe. */
    private SwitchMatcher newSwitchMatcher() {
        return new SwitchMatcher(interpreter,
                interpreter.getExpressionEvaluator().getTypeCoercion(),
                expression -> expression.accept(interpreter.getExpressionEvaluator()));
    }

    @Override
    public Object visitCaseLabel(CaseLabel node) {
        return null;
    }

    @Override
    public Object visitReturnStatement(ReturnStatement node) {
        Object value = null;
        if (node.getExpression() != null) {
            value = node.getExpression().accept(interpreter.getExpressionEvaluator());
        }
        throw new ReturnException(value);
    }

    @Override
    public Object visitThrowStatement(ThrowStatement node) {
        Object exception = node.getExpression().accept(interpreter.getExpressionEvaluator());
        if (exception instanceof Throwable) {
            InterpreterException ex = interpreter.createException(((Throwable) exception).getMessage(), (Throwable) exception);
            throw ex;
        }
        throw interpreter.createException("Thrown object is not a Throwable");
    }

    @Override
    public Object visitTryStatement(TryStatement node) {
        List<Object> resources = new ArrayList<>();
        List<TryStatement.ResourceDeclaration> resourceDecls = node.getResources();
        Throwable pending = null;

        try {
            for (TryStatement.ResourceDeclaration resource : resourceDecls) {
                Object res = resource.getExpression().accept(interpreter.getExpressionEvaluator());
                resources.add(res);
                interpreter.getCurrentEnv().defineVariable(resource.getName(), res);
            }

            try {
                node.getTryBlock().accept(this);
            } catch (ReturnException | BreakException | ContinueException | YieldException e) {
                // Control flow leaving the try block must still close resources and
                // execute the finally block before it propagates.
                pending = e;
            } catch (Throwable e) {
                // Catch Throwable, not just RuntimeException: script code can catch
                // Errors as well (notably AssertionError from `assert`, and
                // OutOfMemoryError/StackOverflowError if a catch type names them).
                pending = e;
                boolean matched = false;

                for (CatchClause catchClause : node.getCatchClauses()) {
                    if (matchesException(e, catchClause.getExceptionTypes())) {
                        matched = true;
                        Environment previous = interpreter.getCurrentEnv();
                        interpreter.setCurrentEnv(interpreter.getCurrentEnv().push());

                        try {
                            Throwable actualException = e.getCause() != null ? e.getCause() : e;
                            interpreter.getCurrentEnv().defineVariable(catchClause.getExceptionName(), actualException);
                            catchClause.getBody().accept(this);
                            pending = null;
                        } catch (Throwable rethrown) {
                            // The catch body throws (or returns/breaks): the finally
                            // block and resource closing below must still run.
                            pending = rethrown;
                        } finally {
                            interpreter.setCurrentEnv(previous);
                        }
                        break;
                    }
                }

                if (!matched) {
                    // No matching catch clause: remember the exception and fall through
                    // to the resource closing/finally handling instead of throwing here.
                    pending = e;
                }
            }
        } catch (Throwable e) {
            // A resource initializer (or other outer bookkeeping) failed.
            pending = e;
        } finally {
            Throwable closeFailure = closeResources(resources, pending);
            if (closeFailure != null) {
                pending = closeFailure;
            }

            if (node.getFinallyBlock() != null) {
                try {
                    node.getFinallyBlock().accept(this);
                } catch (Throwable e) {
                    // An exception thrown by finally supersedes the pending one.
                    if (pending != null && pending != e) {
                        e.addSuppressed(pending);
                    }
                    pending = e;
                }
            }
        }

        if (pending != null) {
            if (pending instanceof RuntimeException) {
                throw (RuntimeException) pending;
            }
            if (pending instanceof Error) {
                throw (Error) pending;
            }
            throw new RuntimeException(pending);
        }

        return null;
    }

    /**
     * Closes all acquired resources in reverse order while attaching any close
     * failure to the pending exception as a suppressed exception.
     *
     * @return the exception that should be propagated (possibly the same instance)
     */
    private Throwable closeResources(List<Object> resources, Throwable primaryException) {
        Throwable pending = primaryException;
        for (int i = resources.size() - 1; i >= 0; i--) {
            Object resource = resources.get(i);
            try {
                if (resource instanceof AutoCloseable) {
                    ((AutoCloseable) resource).close();
                } else if (resource instanceof RuntimeObject) {
                    RuntimeObject runtimeObj = (RuntimeObject) resource;
                    ScriptMethod closeMethod = runtimeObj.getScriptClass().getMethod("close", new ArrayList<>());
                    if (closeMethod != null) {
                        interpreter.invokeMethod(runtimeObj, closeMethod, new ArrayList<>());
                    }
                }
            } catch (Exception e) {
                if (pending != null) {
                    pending.addSuppressed(e);
                } else {
                    pending = e;
                }
            }
        }
        return pending;
    }

    private boolean matchesException(Throwable e, List<Type> exceptionTypes) {
        for (Type type : exceptionTypes) {
            String typeName = type.getName();
            ScriptClass catchClass = interpreter.getGlobalEnv().getClass(typeName);
            if (catchClass == null) {
                catchClass = interpreter.getStdLib().getStandardClass(typeName);
            }
            // All catch-matching semantics live in ExceptionMatcher.
            if (ExceptionMatcher.isCatchable(e, typeName, catchClass)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Object visitCatchClause(CatchClause node) {
        return null;
    }

    @Override
    public Object visitSynchronizedStatement(SynchronizedStatement node) {
        Object lock = node.getLock().accept(interpreter.getExpressionEvaluator());
        if (lock == null) {
            // Java throws NullPointerException for synchronized(null); silently using
            // a fresh monitor object would turn this into a no-op lock.
            throw new NullPointerException("Cannot synchronize on null");
        }
        synchronized (lock) {
            node.getBody().accept(this);
        }
        return null;
    }

    @Override
    public Object visitAssertStatement(AssertStatement node) {
        Object condition = node.getCondition().accept(interpreter.getExpressionEvaluator());
        if (!interpreter.toBoolean(condition)) {
            String message = "";
            if (node.getMessage() != null) {
                message = String.valueOf(node.getMessage().accept(interpreter.getExpressionEvaluator()));
            }
            throw new AssertionError(message);
        }
        return null;
    }

    @Override
    public Object visitBreakStatement(BreakStatement node) {
        throw new BreakException(node.getLabel());
    }

    @Override
    public Object visitContinueStatement(ContinueStatement node) {
        throw new ContinueException(node.getLabel());
    }

    @Override
    public Object visitYieldStatement(YieldStatement node) {
        if (!isInSwitchExpression()) {
            throw new RuntimeException("yield statement is only allowed inside a switch expression");
        }
        Object value = node.getValue().accept(interpreter.getExpressionEvaluator());
        throw new YieldException(value);
    }

    @Override
    public Object visitLabelStatement(LabelStatement node) {
        Statement statement = node.getStatement();
        if (isLoopStatement(statement)) {
            // Labeled loops handle their own break/continue: the loop visitor consumes
            // the label so `continue outer;` reaches the right loop instead of
            // escaping as an uncaught ContinueException.
            String previous = pendingLoopLabel.get();
            pendingLoopLabel.set(node.getLabel());
            try {
                return statement.accept(this);
            } finally {
                pendingLoopLabel.set(previous);
            }
        }
        try {
            return statement.accept(this);
        } catch (BreakException e) {
            if (e.getLabel() != null && e.getLabel().equals(node.getLabel())) {
                return null;
            }
            throw e;
        } catch (ContinueException e) {
            if (e.getLabel() != null && e.getLabel().equals(node.getLabel())) {
                throw new ContinueException(null);
            }
            throw e;
        }
    }

    private static boolean isLoopStatement(Statement statement) {
        return statement instanceof WhileStatement
                || statement instanceof DoStatement
                || statement instanceof ForStatement
                || statement instanceof ForEachStatement;
    }

    @Override
    public Object visitExpressionStatement(ExpressionStatement node) {
        return node.getExpression().accept(interpreter.getExpressionEvaluator());
    }

    @Override
    public Object visitEmptyStatement(EmptyStatement node) {
        return null;
    }

    @Override
    public Object visitLocalClassDeclarationStatement(LocalClassDeclarationStatement node) {
        return node.getTypeDeclaration().accept(interpreter.getDeclarationExecutor());
    }

    @Override
    public Object visitLocalVariableDeclaration(LocalVariableDeclaration node) {
        for (LocalVariableDeclaration.VariableDeclarator declarator : node.getDeclarators()) {
            Object value = null;
            if (declarator.getInitializer() != null) {
                value = declarator.getInitializer().accept(interpreter.getExpressionEvaluator());
                // Array conversions live in TypeConverter (single source of truth)
                // instead of a duplicated switch for every primitive type.
                if (node.getType() != null && node.getType().getArrayDimensions() > 0) {
                    value = TypeConverter.convertToArray(value, arrayTypeFor(node.getType()));
                } else {
                    // Java types a literal by its own form (0 is an int); the declared
                    // type must widen/box the stored value, otherwise `long x = 0` kept
                    // an Integer and later arithmetic silently overflowed at int width.
                    value = ValueConversions.coerce(value, node.getType());
                }
            }
            interpreter.getCurrentEnv().defineVariable(declarator.getName(), value,
                    node.getType() != null ? node.getType().getName() : null);
        }
        return null;
    }

    private Class<?> arrayTypeFor(Type type) {
        int dimensions = type.getArrayDimensions();
        Class<?> component = TypeConstants.getPrimitiveClass(type.getName());
        if (component == null) {
            component = Object.class;
        }
        return java.lang.reflect.Array.newInstance(component, new int[dimensions]).getClass();
    }

    @Override
    public Object visitEnumConstant(EnumConstant node) {
        return null;
    }
}
