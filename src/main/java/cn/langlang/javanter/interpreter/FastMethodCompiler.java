package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Specialize pure static integral methods (guard clauses, integer arithmetic,
 * comparisons, ternaries and calls within the same class) into primitive lambdas.
 * Methods outside that shape decline optimization and keep using the interpreter.
 */
final class FastMethodCompiler {
    /** Sentinel cached for methods that cannot use the specialized path. */
    static final FastMethod DISABLED = new FastMethod(0, false, new boolean[0]);

    private final Map<ScriptMethod, FastMethod> compiled = new IdentityHashMap<>();

    private record Scope(ScriptClass owner, Map<String, Integer> parameterIndex,
                         boolean[] longParameters, boolean longReturn) {}

    /** A compiled expression and its static integral width. */
    private record Val(FastMethod.LongExpr expr, boolean wide) {}

    static FastMethod compile(ScriptMethod method) {
        return new FastMethodCompiler().compileMethod(method);
    }

    private FastMethod compileMethod(ScriptMethod method) {
        if (compiled.containsKey(method)) return compiled.get(method);
        if (!eligible(method)) {
            compiled.put(method, null);
            return null;
        }
        var params = method.getParameters();
        boolean[] longParams = new boolean[params.size()];
        Map<String, Integer> names = new HashMap<>();
        for (int i = 0; i < params.size(); i++) {
            ParameterDeclaration param = params.get(i);
            longParams[i] = "long".equals(param.getType().getName());
            if (names.put(param.getName(), i) != null) {
                compiled.put(method, null);
                return null;
            }
        }
        boolean longReturn = "long".equals(method.getReturnType().getName());
        // Publish the placeholder before the body so direct and mutual recursion can refer to it.
        FastMethod target = new FastMethod(params.size(), longReturn, longParams);
        compiled.put(method, target);
        var scope = new Scope(method.getDeclaringClass(), names, longParams, longReturn);
        Val body = sequence(method.getBody().getStatements(), 0, null, scope);
        if (body == null || body.wide() != longReturn) {
            compiled.put(method, null);
            return null;
        }
        target.body = body.expr();
        return target;
    }

    private static boolean eligible(ScriptMethod method) {
        if (method == null || method.isConstructor() || !method.isStatic() || method.isAbstract()
                || method.getNativeImplementation() != null || method.getBody() == null
                || method.isVarArgs() || method.isGenericMethod()) {
            return false;
        }
        if (!isIntegral(method.getReturnType())) return false;
        var params = method.getParameters();
        if (params.size() > 4) return false;
        for (var param : params) {
            if (param.isVarArgs() || !isIntegral(param.getType())) return false;
        }
        return true;
    }

    private static boolean isIntegral(Type type) {
        if (type == null || type.getArrayDimensions() != 0) return false;
        String name = type.getName();
        return "int".equals(name) || "long".equals(name);
    }

    private Val statement(Statement statement, Val rest, Scope scope) {
        if (statement instanceof ReturnStatement result) {
            if (result.getExpression() == null) return null;
            Val value = expression(result.getExpression(), scope);
            if (value == null) return null;
            // int may widen to long; a long expression cannot narrow back to int.
            if (!scope.longReturn() && value.wide()) return null;
            return new Val(value.expr(), scope.longReturn());
        }
        if (statement instanceof EmptyStatement) return rest;
        if (statement instanceof BlockStatement block) {
            return sequence(block.getStatements(), 0, rest, scope);
        }
        if (statement instanceof IfStatement branch) {
            FastMethod.LongCond condition = condition(branch.getCondition(), scope);
            if (condition == null) return null;
            Val yes = statement(branch.getThenStatement(), rest, scope);
            if (yes == null) return null;
            Val no;
            if (branch.getElseStatement() == null) {
                if (rest == null) return null;
                no = rest;
            } else {
                no = statement(branch.getElseStatement(), rest, scope);
                if (no == null) return null;
            }
            if (yes.wide() != no.wide()) return null;
            FastMethod.LongExpr left = yes.expr();
            FastMethod.LongExpr right = no.expr();
            return new Val((a0, a1, a2, a3) -> condition.test(a0, a1, a2, a3)
                    ? left.eval(a0, a1, a2, a3) : right.eval(a0, a1, a2, a3), yes.wide());
        }
        return null;
    }

    private Val sequence(List<Statement> statements, int index, Val fallback, Scope scope) {
        if (index >= statements.size()) return fallback;
        Val rest = sequence(statements, index + 1, fallback, scope);
        return statement(statements.get(index), rest, scope);
    }

    private FastMethod.LongCond condition(Expression expression, Scope scope) {
        if (expression instanceof ParenthesizedExpression parens) {
            return condition(parens.getExpression(), scope);
        }
        if (expression instanceof LiteralExpression literal && literal.getValue() instanceof Boolean value) {
            return (a0, a1, a2, a3) -> value;
        }
        if (expression instanceof UnaryExpression unary && unary.getOperator() == TokenType.NOT) {
            FastMethod.LongCond inner = condition(unary.getOperand(), scope);
            if (inner == null) return null;
            return (a0, a1, a2, a3) -> !inner.test(a0, a1, a2, a3);
        }
        if (expression instanceof BinaryExpression binary) {
            var operator = binary.getOperator();
            if (operator == TokenType.AND || operator == TokenType.OR) {
                FastMethod.LongCond left = condition(binary.getLeft(), scope);
                FastMethod.LongCond right = condition(binary.getRight(), scope);
                if (left == null || right == null) return null;
                if (operator == TokenType.AND) {
                    return (a0, a1, a2, a3) -> left.test(a0, a1, a2, a3) && right.test(a0, a1, a2, a3);
                }
                return (a0, a1, a2, a3) -> left.test(a0, a1, a2, a3) || right.test(a0, a1, a2, a3);
            }
            Val left = expression(binary.getLeft(), scope);
            Val right = expression(binary.getRight(), scope);
            if (left == null || right == null) return null;
            FastMethod.LongExpr l = left.expr();
            FastMethod.LongExpr r = right.expr();
            return switch (operator) {
                case LT -> (a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) < r.eval(a0, a1, a2, a3);
                case LE -> (a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) <= r.eval(a0, a1, a2, a3);
                case GT -> (a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) > r.eval(a0, a1, a2, a3);
                case GE -> (a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) >= r.eval(a0, a1, a2, a3);
                case EQ -> (a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) == r.eval(a0, a1, a2, a3);
                case NE -> (a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) != r.eval(a0, a1, a2, a3);
                default -> null;
            };
        }
        return null;
    }

    private Val expression(Expression expression, Scope scope) {
        if (expression instanceof ParenthesizedExpression parens) {
            return expression(parens.getExpression(), scope);
        }
        if (expression instanceof LiteralExpression literal) {
            if (literal.getValue() instanceof Integer value) {
                return new Val((a0, a1, a2, a3) -> value, false);
            }
            if (literal.getValue() instanceof Long value) {
                return new Val((a0, a1, a2, a3) -> value, true);
            }
            return null;
        }
        if (expression instanceof IdentifierExpression id) {
            Integer index = scope.parameterIndex().get(id.getName());
            if (index == null) return null;
            boolean wide = scope.longParameters()[index];
            FastMethod.LongExpr access = switch (index) {
                case 0 -> (a0, a1, a2, a3) -> a0;
                case 1 -> (a0, a1, a2, a3) -> a1;
                case 2 -> (a0, a1, a2, a3) -> a2;
                case 3 -> (a0, a1, a2, a3) -> a3;
                default -> null;
            };
            return access == null ? null : new Val(access, wide);
        }
        if (expression instanceof UnaryExpression unary) {
            Val value = expression(unary.getOperand(), scope);
            if (value == null) return null;
            var operator = unary.getOperator();
            FastMethod.LongExpr inner = value.expr();
            if (operator == TokenType.PLUS) return value;
            if (operator == TokenType.MINUS) {
                if (value.wide()) return new Val((a0, a1, a2, a3) -> -inner.eval(a0, a1, a2, a3), true);
                return new Val((a0, a1, a2, a3) -> (int) -inner.eval(a0, a1, a2, a3), false);
            }
            if (operator == TokenType.TILDE) {
                if (value.wide()) return new Val((a0, a1, a2, a3) -> ~inner.eval(a0, a1, a2, a3), true);
                return new Val((a0, a1, a2, a3) -> (int) ~inner.eval(a0, a1, a2, a3), false);
            }
            return null;
        }
        if (expression instanceof BinaryExpression binary) {
            Val left = expression(binary.getLeft(), scope);
            Val right = expression(binary.getRight(), scope);
            if (left == null || right == null) return null;
            return arithmetic(binary.getOperator(), left, right);
        }
        if (expression instanceof TernaryExpression ternary) {
            FastMethod.LongCond condition = condition(ternary.getCondition(), scope);
            Val yes = expression(ternary.getTrueExpression(), scope);
            Val no = expression(ternary.getFalseExpression(), scope);
            if (condition == null || yes == null || no == null) return null;
            boolean wide = yes.wide() || no.wide();
            FastMethod.LongExpr left = yes.expr();
            FastMethod.LongExpr right = no.expr();
            if (wide) {
                return new Val((a0, a1, a2, a3) -> condition.test(a0, a1, a2, a3)
                        ? left.eval(a0, a1, a2, a3) : right.eval(a0, a1, a2, a3), true);
            }
            return new Val((a0, a1, a2, a3) -> (int) (condition.test(a0, a1, a2, a3)
                    ? left.eval(a0, a1, a2, a3) : right.eval(a0, a1, a2, a3)), false);
        }
        if (expression instanceof MethodInvocationExpression call) {
            return call(call, scope);
        }
        return null;
    }

    private static Val arithmetic(TokenType operator, Val left, Val right) {
        FastMethod.LongExpr l = left.expr();
        FastMethod.LongExpr r = right.expr();
        // Shifts use the promoted type of the left operand only.
        if (operator == TokenType.LSHIFT || operator == TokenType.RSHIFT || operator == TokenType.URSHIFT) {
            boolean wide = left.wide();
            if (operator == TokenType.LSHIFT) {
                if (wide) return new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) << (int) r.eval(a0, a1, a2, a3), true);
                return new Val((a0, a1, a2, a3) -> (int) ((int) l.eval(a0, a1, a2, a3) << (int) r.eval(a0, a1, a2, a3)), false);
            }
            if (operator == TokenType.RSHIFT) {
                if (wide) return new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) >> (int) r.eval(a0, a1, a2, a3), true);
                return new Val((a0, a1, a2, a3) -> (int) ((int) l.eval(a0, a1, a2, a3) >> (int) r.eval(a0, a1, a2, a3)), false);
            }
            if (wide) return new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) >>> (int) r.eval(a0, a1, a2, a3), true);
            return new Val((a0, a1, a2, a3) -> (int) ((int) l.eval(a0, a1, a2, a3) >>> (int) r.eval(a0, a1, a2, a3)), false);
        }
        boolean wide = left.wide() || right.wide();
        if (wide) {
            return switch (operator) {
                case PLUS -> new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) + r.eval(a0, a1, a2, a3), true);
                case MINUS -> new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) - r.eval(a0, a1, a2, a3), true);
                case STAR -> new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) * r.eval(a0, a1, a2, a3), true);
                case AMPERSAND -> new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) & r.eval(a0, a1, a2, a3), true);
                case PIPE -> new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) | r.eval(a0, a1, a2, a3), true);
                case CARET -> new Val((a0, a1, a2, a3) -> l.eval(a0, a1, a2, a3) ^ r.eval(a0, a1, a2, a3), true);
                default -> null;
            };
        }
        return switch (operator) {
            case PLUS -> new Val((a0, a1, a2, a3) -> (int) (l.eval(a0, a1, a2, a3) + r.eval(a0, a1, a2, a3)), false);
            case MINUS -> new Val((a0, a1, a2, a3) -> (int) (l.eval(a0, a1, a2, a3) - r.eval(a0, a1, a2, a3)), false);
            case STAR -> new Val((a0, a1, a2, a3) -> (int) (l.eval(a0, a1, a2, a3) * r.eval(a0, a1, a2, a3)), false);
            case AMPERSAND -> new Val((a0, a1, a2, a3) -> (int) (l.eval(a0, a1, a2, a3) & r.eval(a0, a1, a2, a3)), false);
            case PIPE -> new Val((a0, a1, a2, a3) -> (int) (l.eval(a0, a1, a2, a3) | r.eval(a0, a1, a2, a3)), false);
            case CARET -> new Val((a0, a1, a2, a3) -> (int) (l.eval(a0, a1, a2, a3) ^ r.eval(a0, a1, a2, a3)), false);
            default -> null;
        };
    }

    private Val call(MethodInvocationExpression call, Scope scope) {
        if (call.getTarget() != null || !call.getTypeArguments().isEmpty()) return null;
        var arguments = call.getArguments();
        int count = arguments.size();
        if (count > 4) return null;
        List<Val> values = new ArrayList<>(count);
        for (var argument : arguments) {
            Val value = expression(argument, scope);
            if (value == null) return null;
            values.add(value);
        }
        ScriptMethod selected = resolve(scope.owner(), call.getMethodName(), values);
        if (selected == null) return null;
        FastMethod target = compileMethod(selected);
        if (target == null || target.arity != count) return null;
        boolean resultWide = target.longReturn();
        if (count == 0) {
            return new Val((a0, a1, a2, a3) -> target.invoke(0, 0, 0, 0), resultWide);
        }
        FastMethod.LongExpr e0 = values.get(0).expr();
        if (count == 1) {
            return new Val((a0, a1, a2, a3) -> target.invoke(e0.eval(a0, a1, a2, a3), 0, 0, 0), resultWide);
        }
        FastMethod.LongExpr e1 = values.get(1).expr();
        if (count == 2) {
            return new Val((a0, a1, a2, a3) -> target.invoke(
                    e0.eval(a0, a1, a2, a3), e1.eval(a0, a1, a2, a3), 0, 0), resultWide);
        }
        FastMethod.LongExpr e2 = values.get(2).expr();
        if (count == 3) {
            return new Val((a0, a1, a2, a3) -> target.invoke(
                    e0.eval(a0, a1, a2, a3), e1.eval(a0, a1, a2, a3), e2.eval(a0, a1, a2, a3), 0), resultWide);
        }
        FastMethod.LongExpr e3 = values.get(3).expr();
        return new Val((a0, a1, a2, a3) -> target.invoke(
                e0.eval(a0, a1, a2, a3), e1.eval(a0, a1, a2, a3),
                e2.eval(a0, a1, a2, a3), e3.eval(a0, a1, a2, a3)), resultWide);
    }

    /** Conservative resolution: any eligible overload outside the exact integral shapes declines. */
    private static ScriptMethod resolve(ScriptClass owner, String name, List<Val> arguments) {
        if (owner == null) return null;
        List<ScriptMethod> candidates = owner.getMethods(name);
        if (candidates == null) return null;
        int count = arguments.size();
        ScriptMethod best = null;
        int bestScore = -1;
        for (ScriptMethod candidate : candidates) {
            var params = candidate.getParameters();
            int fixed = candidate.isVarArgs() && !params.isEmpty() ? params.size() - 1 : params.size();
            boolean mayApply = candidate.isVarArgs() ? count >= fixed : params.size() == count;
            if (!mayApply) continue;
            // Any applicable overload we cannot model makes Java's choice uncertain.
            if (candidate.isVarArgs() || candidate.isGenericMethod() || !candidate.isStatic()
                    || candidate.getDeclaringClass() != owner) {
                return null;
            }
            int score = 0;
            boolean compatible = true;
            for (int i = 0; i < count; i++) {
                Type paramType = params.get(i).getType();
                if (!isIntegral(paramType)) return null;
                boolean paramWide = "long".equals(paramType.getName());
                if (!paramWide && arguments.get(i).wide()) {
                    compatible = false;
                    break;
                }
                score += paramWide == arguments.get(i).wide() ? 2 : 1;
            }
            if (!compatible) continue;
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            } else if (score == bestScore) {
                return null;
            }
        }
        return best;
    }
}
