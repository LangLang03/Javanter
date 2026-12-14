package cn.langlang.javanter.interpreter.executor;

import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.interpreter.evaluator.InstanceField;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.environment.Variable;
import java.lang.reflect.Array;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Bind a hot loop to primitive operations for this invocation only. Binding never runs script code.
 * Reject the entire loop if any part might observe the buffered locals or change their types.
 */
final class IntegralLoop {
    // Bound the call depth of composed operations, including long lists of statements.
    private static final int MAX_EXPRESSIONS = 128;
    private final Environment scope;
    private final Map<Variable, Local> locals = new IdentityHashMap<>();
    private int expressions;

    private IntegralLoop(Environment scope) { this.scope = scope; }

    static boolean tryRun(Environment scope, Expression condition, Statement body, List<Expression> updates) {
        var loop = new IntegralLoop(scope);
        var test = loop.condition(condition);
        if (test == null) return false;
        var step = loop.statement(body);
        if (step == null) return false;
        for (var update : updates) {
            // Keep the update and body call sites separate for JVM inlining.
            var value = loop.expression(update);
            Runnable action = value != null ? value.eval::getAsLong : loop.fieldUpdate(update);
            if (action == null) return false;
            step = sequence(step, action);
        }
        try {
            while (test.getAsBoolean()) step.run();
        } finally {
            loop.flush();
        }
        return true;
    }

    static boolean tryEach(Environment outer, ForEachStatement node, Object source) {
        if (!(source instanceof int[] || source instanceof long[])) return false;
        var type = node.getVariable().getType();
        if (type == null || type.getArrayDimensions() != 0) return false;
        String declared = type.getName();
        if (!("int".equals(declared) || "long".equals(declared) || "var".equals(declared))) return false;

        // Supported bodies cannot capture the iteration variable. Reuse one private slot,
        // loading each element just before its iteration so writes to later elements are visible.
        var scope = outer.push();
        String name = node.getVariable().getDeclarators().get(0).getName();
        if (source instanceof int[]) scope.defineVariable(name, 0, declared);
        else scope.defineVariable(name, 0L, declared);
        var loop = new IntegralLoop(scope);
        var element = loop.locals.computeIfAbsent(scope.resolve(name), Local::new);
        var body = loop.statement(node.getBody());
        if (body == null) return false;
        try {
            if (source instanceof int[] ints) {
                for (int value : ints) { element.set(value); body.run(); }
            } else {
                for (long value : (long[]) source) { element.set(value); body.run(); }
            }
        } finally {
            loop.flush();
        }
        return true;
    }

    private void flush() {
        // A failed operation can leave earlier assignments in the same iteration visible.
        for (var local : locals.values()) local.flush();
    }

    private static final class Local {
        final Variable slot;
        final boolean wide;
        long value;
        boolean written;

        Local(Variable slot) {
            this.slot = slot;
            var initial = (Number) slot.storedValue();
            this.wide = initial instanceof Long;
            this.value = initial.longValue();
        }

        Value read() { return new Value(wide, () -> value); }

        long set(long next) {
            written = true;
            value = wide ? next : (int) next;
            return value;
        }

        void flush() {
            if (!written) return;
            if (wide) slot.set(value);
            else slot.set((int) value);
        }
    }

    private Variable binding(Expression expr) {
        if (!(unwrap(expr) instanceof IdentifierExpression id)) return null;
        return scope.resolvePrivateLocal(id.getName());
    }

    private Local local(Expression expr) {
        var slot = binding(expr);
        if (slot == null || !(slot.storedValue() instanceof Integer || slot.storedValue() instanceof Long)) return null;
        return locals.computeIfAbsent(slot, Local::new);
    }

    // The supported scalar stores cannot reassign an array reference. Elements stay live for aliases.
    private Element element(ArrayAccessExpression access) {
        var slot = binding(access.getArray());
        Object array = slot == null ? null : slot.storedValue();
        if (!(array instanceof int[] || array instanceof long[])) return null;
        var index = expression(access.getIndex());
        return index == null ? null : new Element(array, array instanceof long[], index.eval);
    }

    private record Element(Object array, boolean wide, LongSupplier index) {
        long get(int i) { return wide ? ((long[]) array)[i] : ((int[]) array)[i]; }

        long set(int i, long next) {
            if (wide) return ((long[]) array)[i] = next;
            return ((int[]) array)[i] = (int) next;
        }

        Value increment(int delta, boolean prefix) {
            return new Value(wide, () -> {
                int i = (int) index.getAsLong();
                long old = get(i);
                long next = set(i, old + delta);
                return prefix ? next : old;
            });
        }

        Value assign(TokenType op, Value rhs) {
            if (rhs == null) return null;
            // Plain assignment checks bounds after the RHS. Compound assignment reads first.
            if (op == TokenType.ASSIGN) return new Value(wide, () -> set((int) index.getAsLong(), rhs.eval.getAsLong()));
            // Each bound expression owns its temporary, even for nested writes to the same array.
            class Operand { long old; }
            var operand = new Operand();
            var result = arithmetic(op, new Value(wide, () -> operand.old), rhs);
            if (result == null) return null;
            return new Value(wide, () -> {
                int i = (int) index.getAsLong();
                operand.old = get(i);
                return set(i, result.eval.getAsLong());
            });
        }
    }

    private static Expression unwrap(Expression expr) {
        while (expr instanceof ParenthesizedExpression parens) expr = parens.getExpression();
        return expr;
    }

    private static Runnable sequence(Runnable first, Runnable second) {
        return () -> { first.run(); second.run(); };
    }

    private Runnable fieldUpdate(Expression expr) {
        if (expressions > MAX_EXPRESSIONS) return null;
        // A standalone field update can use live boxed storage without assuming its current width.
        if (unwrap(expr) instanceof AssignmentExpression assignment) {
            var field = InstanceField.forLoop(scope, unwrap(assignment.getTarget()));
            if (field == null) return null;
            var rhs = expression(assignment.getValue());
            return rhs == null ? null : field.assignment(assignment.getOperator(), rhs::boxed);
        }
        if (unwrap(expr) instanceof UnaryExpression unary) {
            var field = InstanceField.forLoop(scope, unwrap(unary.getOperand()));
            if (field != null) return field.increment(unary.getOperator());
        }
        return null;
    }

    private Runnable statement(Statement statement) {
        if (statement instanceof ExpressionStatement node) {
            var value = expression(node.getExpression());
            return value != null ? value.eval::getAsLong : fieldUpdate(node.getExpression());
        }
        if (statement instanceof BlockStatement block) {
            Runnable result = null;
            for (var child : block.getStatements()) {
                var action = statement(child);
                if (action == null) return null;
                result = result == null ? action : sequence(result, action);
            }
            return result;
        }
        if (statement instanceof IfStatement branch) {
            var test = condition(branch.getCondition());
            var yes = statement(branch.getThenStatement());
            Runnable no = branch.getElseStatement() == null ? () -> {} : statement(branch.getElseStatement());
            if (test == null || yes == null || no == null) return null;
            return () -> { if (test.getAsBoolean()) yes.run(); else no.run(); };
        }
        return null;
    }

    private BooleanSupplier condition(Expression condition) {
        if (!(unwrap(condition) instanceof BinaryExpression binary)) return null;
        var a = expression(binary.getLeft());
        var b = expression(binary.getRight());
        if (a == null || b == null) return null;
        LongSupplier left = a.eval, right = b.eval;
        return switch (binary.getOperator()) {
            case LT -> () -> left.getAsLong() < right.getAsLong();
            case LE -> () -> left.getAsLong() <= right.getAsLong();
            case GT -> () -> left.getAsLong() > right.getAsLong();
            case GE -> () -> left.getAsLong() >= right.getAsLong();
            case NE -> () -> left.getAsLong() != right.getAsLong();
            case EQ -> () -> left.getAsLong() == right.getAsLong();
            default -> null;
        };
    }

    private record Value(boolean wide, LongSupplier eval) {
        Object boxed() {
            if (wide) return eval.getAsLong();
            return (int) eval.getAsLong();
        }
    }

    private Value expression(Expression expression) {
        if (++expressions > MAX_EXPRESSIONS) return null;
        var expr = unwrap(expression);
        if (expr instanceof LiteralExpression literal) {
            if (literal.getValue() instanceof Integer i) return new Value(false, () -> i);
            if (literal.getValue() instanceof Long l) return new Value(true, () -> l);
        } else if (expr instanceof IdentifierExpression) {
            var source = local(expr);
            if (source != null) return source.read();
        } else if (expr instanceof FieldAccessExpression access && access.getFieldName().equals("length")) {
            var slot = binding(access.getTarget());
            Object array = slot == null ? null : slot.storedValue();
            if (array == null || !array.getClass().isArray()) return null;
            int length = Array.getLength(array);
            return new Value(false, () -> length);
        } else if (expr instanceof ArrayAccessExpression access) {
            var source = element(access);
            if (source != null) return new Value(source.wide, () -> source.get((int) source.index.getAsLong()));
        } else if (expr instanceof UnaryExpression unary) {
            var op = unary.getOperator();
            if (op != TokenType.PLUSPLUS && op != TokenType.MINUSMINUS) return null;
            int delta = op == TokenType.PLUSPLUS ? 1 : -1;
            boolean prefix = unary.isPrefix();
            if (unwrap(unary.getOperand()) instanceof ArrayAccessExpression access) {
                var target = element(access);
                return target == null ? null : target.increment(delta, prefix);
            }
            var target = local(unary.getOperand());
            if (target == null || !target.slot.acceptsIntegralResult(target.wide)) return null;
            return new Value(target.wide, () -> {
                long old = target.value;
                long next = target.set(old + delta);
                return prefix ? next : old;
            });
        } else if (expr instanceof BinaryExpression binary) {
            return arithmetic(binary.getOperator(), expression(binary.getLeft()), expression(binary.getRight()));
        } else if (expr instanceof AssignmentExpression assignment) {
            if (unwrap(assignment.getTarget()) instanceof ArrayAccessExpression access) {
                var target = element(access);
                return target == null ? null : target.assign(assignment.getOperator(), expression(assignment.getValue()));
            }
            var target = local(assignment.getTarget());
            if (target == null) return null;
            var rhs = expression(assignment.getValue());
            var op = assignment.getOperator();
            var result = op == TokenType.ASSIGN ? rhs : arithmetic(op, target.read(), rhs);
            if (result == null || !target.slot.acceptsIntegralResult(result.wide)) return null;
            return new Value(target.wide, () -> target.set(result.eval.getAsLong()));
        }
        return null;
    }

    private static Value arithmetic(TokenType op, Value a, Value b) {
        if (a == null || b == null) return null;
        LongSupplier left = a.eval, right = b.eval;
        // Keep independent call sites so the JVM can inline different operators in the same loop.
        LongSupplier operation = switch (op) {
            case PLUS, PLUS_ASSIGN -> () -> left.getAsLong() + right.getAsLong();
            case MINUS, MINUS_ASSIGN -> () -> left.getAsLong() - right.getAsLong();
            case STAR, STAR_ASSIGN -> () -> left.getAsLong() * right.getAsLong();
            case SLASH, SLASH_ASSIGN -> () -> left.getAsLong() / right.getAsLong();
            case PERCENT, PERCENT_ASSIGN -> () -> left.getAsLong() % right.getAsLong();
            case AMPERSAND, AND_ASSIGN -> () -> left.getAsLong() & right.getAsLong();
            case PIPE, OR_ASSIGN -> () -> left.getAsLong() | right.getAsLong();
            case CARET, XOR_ASSIGN -> () -> left.getAsLong() ^ right.getAsLong();
            default -> null;
        };
        if (operation == null) return null;
        // Narrow each int subexpression before its parent can promote it to long.
        return a.wide || b.wide ? new Value(true, operation) : new Value(false, () -> (int) operation.getAsLong());
    }
}
