package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.runtime.reflect.ReflectionAnnotations;
import cn.langlang.javanter.runtime.NumericUtils;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.ValueConversions;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.nativesupport.TypeRegistry;
import java.util.*;

public final class ExpressionEvaluator extends AbstractASTVisitor<Object> {
    private final Interpreter interpreter;
    private final TypeRegistry typeRegistry;
    private final TypeCoercion typeCoercion;
    private final InvocationEvaluator invocationEvaluator;
    private final FieldAccessEvaluator fieldAccessEvaluator;
    private final SwitchMatcher switchMatcher;
    private final Locations locations;
    private final Names names;

    public SwitchMatcher switches() { return switchMatcher; }

    public ExpressionEvaluator(Interpreter interpreter) {
        this.interpreter = interpreter;
        this.typeRegistry = new TypeRegistry(interpreter);
        this.locations = new Locations(interpreter);
        this.names = new Names(interpreter, typeRegistry);
        this.typeCoercion = new TypeCoercion(interpreter, typeRegistry);
        this.invocationEvaluator = new InvocationEvaluator(interpreter);
        this.fieldAccessEvaluator = new FieldAccessEvaluator(this::eval, interpreter, typeRegistry);
        this.switchMatcher = new SwitchMatcher(interpreter, typeCoercion, this::eval);
    }

    /** Evaluation callback used by extracted evaluator components. */
    Object eval(Expression expression) {
        return expression.accept(this);
    }

    @Override
    public Object visitLiteralExpression(LiteralExpression node) {
        return node.getValue();
    }

    @Override
    public Object visitIdentifierExpression(IdentifierExpression node) {
        return names.read(node.getName());
    }

    @Override
    public Object visitBinaryExpression(BinaryExpression node) {
        Object left = eval(node.getLeft());
        var operator = node.getOperator();
        if (operator == TokenType.AND) return interpreter.toBoolean(left) && interpreter.toBoolean(eval(node.getRight()));
        if (operator == TokenType.OR) return interpreter.toBoolean(left) || interpreter.toBoolean(eval(node.getRight()));
        Object right = eval(node.getRight());
        // Primitive fast path: arithmetic and comparisons dominate interpreted loops and recursion.
        if (left instanceof Integer a && right instanceof Integer b) {
            switch (operator) {
                case PLUS: return a + b;
                case MINUS: return a - b;
                case STAR: return a * b;
                case SLASH: return a / b;
                case PERCENT: return a % b;
                case EQ: return a.intValue() == b.intValue();
                case NE: return a.intValue() != b.intValue();
                case LT: return a < b;
                case LE: return a <= b;
                case GT: return a > b;
                case GE: return a >= b;
                case AMPERSAND: return a & b;
                case PIPE: return a | b;
                case CARET: return a ^ b;
                case LSHIFT: return a << b;
                case RSHIFT: return a >> b;
                case URSHIFT: return a >>> b;
                default: break;
            }
        } else if (left instanceof Long a && right instanceof Long b) {
            switch (operator) {
                case PLUS: return a + b;
                case MINUS: return a - b;
                case STAR: return a * b;
                case SLASH: return a / b;
                case PERCENT: return a % b;
                case EQ: return a.longValue() == b.longValue();
                case NE: return a.longValue() != b.longValue();
                case LT: return a < b;
                case LE: return a <= b;
                case GT: return a > b;
                case GE: return a >= b;
                case AMPERSAND: return a & b;
                case PIPE: return a | b;
                case CARET: return a ^ b;
                case LSHIFT: return a << b.intValue();
                case RSHIFT: return a >> b.intValue();
                case URSHIFT: return a >>> b.intValue();
                default: break;
            }
        }
        return Operators.binary(operator, left, right);
    }

    @Override
    public Object visitUnaryExpression(UnaryExpression node) {
        var operator = node.getOperator();
        if (operator == TokenType.PLUSPLUS || operator == TokenType.MINUSMINUS) {
            var slot = locations.bind(node.getOperand());
            Object old = slot.get();
            Object updated = slot.set(operator == TokenType.PLUSPLUS ? NumericUtils.increment(old) : NumericUtils.decrement(old));
            return node.isPrefix() ? updated : old;
        }
        Object operand = eval(node.getOperand());
        return switch (operator) {
            case MINUS -> NumericUtils.negate(operand);
            case PLUS -> operand;
            case NOT -> !interpreter.toBoolean(operand);
            case TILDE -> NumericUtils.bitwiseNot(operand);
            default -> throw new IllegalArgumentException("Invalid unary operator: " + operator);
        };
    }

    @Override
    public Object visitTernaryExpression(TernaryExpression node) {
        return eval(interpreter.toBoolean(eval(node.getCondition())) ? node.getTrueExpression() : node.getFalseExpression());
    }

    @Override
    public Object visitAssignmentExpression(AssignmentExpression node) {
        var slot = locations.bind(node.getTarget());
        if (node.getOperator() == TokenType.ASSIGN) return slot.set(eval(node.getValue()));
        return slot.set(Operators.binary(node.getOperator(), slot.get(), eval(node.getValue())));
    }

    @Override
    public Object visitMethodInvocationExpression(MethodInvocationExpression node) {
        return invocationEvaluator.evaluate(node);
    }

    @Override
    public Object visitFieldAccessExpression(FieldAccessExpression node) {
        return fieldAccessEvaluator.evaluate(node);
    }

    @Override
    public Object visitArrayAccessExpression(ArrayAccessExpression node) {
        return Locations.readElement(eval(node.getArray()), ValueConversions.toInt(eval(node.getIndex())));
    }

    @Override
    public Object visitNewObjectExpression(NewObjectExpression node) {
        List<ASTNode> anonymousClassBody = node.getAnonymousClassBody();

        if (anonymousClassBody != null && !anonymousClassBody.isEmpty()) {
            return AnonymousClassFactory.create(node, interpreter, interpreter::evaluateExpression);
        }

        ScriptClass scriptClass = interpreter.resolveClass(node.getType());
        List<Object> args = invocationEvaluator.arguments(node.getArguments());

        if (scriptClass == null) {
            Class<?> hostClass = interpreter.resolveHostClass(node.getType().getName());
            if (hostClass == null) {
                throw new RuntimeException("Cannot find class: '"
                        + node.getType().getName() + "'");
            }
            return interpreter.getStdLib().createObject(hostClass, args);
        }

        return interpreter.instantiate(scriptClass, args);
    }

    @Override
    public Object visitNewArrayExpression(NewArrayExpression node) {
        Type elementType = node.getElementType();
        List<Expression> dimensions = node.getDimensions();

        if (dimensions.isEmpty()) {
            return ArrayFactory.createWithInitializer(elementType, node.getInitializer(),
                    expression -> expression.accept(this));
        }

        int[] dims = new int[dimensions.size()];
        for (int i = 0; i < dimensions.size(); i++) {
            dims[i] = ValueConversions.toInt(dimensions.get(i).accept(this));
        }

        return ArrayFactory.createArray(elementType, dims);
    }

    @Override
    public Object visitArrayInitializerExpression(ArrayInitializerExpression node) {
        Object[] array = new Object[node.getElements().size()];
        for (int i = 0; i < node.getElements().size(); i++) {
            array[i] = node.getElements().get(i).accept(this);
        }
        return array;
    }

    @Override
    public Object visitCastExpression(CastExpression node) {
        Object value = node.getExpression().accept(this);
        Type targetType = node.getType();

        return typeCoercion.cast(value, targetType, node.getAdditionalBounds());
    }

    public Object visitInstanceOfExpression(InstanceOfExpression node) {
        Object value = node.getExpression().accept(this);

        if (value == null && !node.hasPattern()) return false;

        Type checkType = node.getType();
        ScriptClass checkClass = interpreter.resolveClass(checkType);

        boolean result = false;

        if (checkClass == null) {
            String typeName = checkType.getName();
            int arrayDims = checkType.getArrayDimensions();

            if (arrayDims > 0) {
                if (!typeCoercion.canResolveArrayType(typeName)) {
                    throw new RuntimeException("Cannot resolve type '" + typeName
                            + "[]' in instanceof expression");
                }
                result = typeCoercion.checkArrayInstance(value, typeName);
            } else {
                Class<?> typeClass = typeRegistry.getClassLiteral(typeName);
                if (typeClass == null) {
                    // Imported or fully-qualified host type.
                    typeClass = interpreter.resolveHostClass(typeName);
                }
                if (typeClass != null) {
                    result = typeClass.isInstance(value)
                            || (value instanceof ScriptClass
                                && (typeClass == Class.class || typeClass == Object.class));
                } else {
                    // Unresolvable types must fail loudly instead of silently
                    // evaluating to false.
                    throw new RuntimeException("Cannot resolve type '" + typeName
                            + "' in instanceof expression");
                }
            }
        } else {
            if (value instanceof RuntimeObject) {
                ScriptClass valueClass = ((RuntimeObject) value).getScriptClass();
                result = checkClass.isAssignableFrom(valueClass);
            } else if (value != null) {
                // Host object checked against a script type: defer to the (now
                // complete) ScriptClass.isInstance implementation.
                result = checkClass.isInstance(value);
            }
        }

        if (result && node.hasPattern() && node.getPatternVariable() != null) {
            interpreter.getCurrentEnv().defineVariable(node.getPatternVariable(), value);
        }

        return result;
    }

    @Override
    public Object visitThisExpression(ThisExpression node) {
        RuntimeObject thisObj = interpreter.getCurrentEnv().getThisObject();
        if (thisObj == null) {
            ScriptClass currentClass = interpreter.getCurrentEnv().getCurrentClass();
            if (currentClass != null) {
                throw new RuntimeException("Cannot use 'this' in static context of class '" + currentClass.getName() + "'");
            }
            throw new RuntimeException("Cannot use 'this' outside of instance context");
        }
        return thisObj;
    }

    @Override
    public Object visitSuperExpression(SuperExpression node) {
        RuntimeObject thisObj = interpreter.getCurrentEnv().getThisObject();
        if (thisObj == null) {
            ScriptClass currentClass = interpreter.getCurrentEnv().getCurrentClass();
            if (currentClass != null) {
                throw new RuntimeException("Cannot use 'super' in static context of class '" + currentClass.getName() + "'");
            }
            throw new RuntimeException("Cannot use 'super' outside of instance context");
        }

        String interfaceName = node.getClassName();

        if (interfaceName != null) {
            ScriptClass interfaceClass = interpreter.getGlobalEnv().getClass(interfaceName);
            if (interfaceClass != null) {
                return new InterfaceSuperObject(thisObj, interfaceClass);
            }
        }

        if (thisObj.getScriptClass().getSuperClass() != null) {
            return new SuperObject(thisObj, thisObj.getScriptClass().getSuperClass());
        }
        throw new RuntimeException("Cannot use 'super' in class '" + thisObj.getScriptClass().getName() +
            "' that has no superclass");
    }

    @Override
    public Object visitClassLiteralExpression(ClassLiteralExpression node) {
        Type type = node.getType();
        String typeName = type.getName();
        int arrayDims = type.getArrayDimensions();

        if (typeName == null) {
            return interpreter.resolveClass(type);
        }

        Class<?> typeClass = typeRegistry.getClassLiteral(typeName);
        if (typeClass != null) {
            if (arrayDims > 0) {
                return ArrayFactory.getArrayClass(typeClass, arrayDims);
            }
            return typeClass;
        }

        if (arrayDims > 0) {
            Class<?> componentType = ArrayFactory.getPrimitiveArrayType(typeName);
            if (componentType != null) {
                return ArrayFactory.getArrayClass(componentType, arrayDims);
            }
        }

        ScriptClass scriptClass = interpreter.resolveClass(type);
        if (scriptClass != null) {
            return scriptClass;
        }

        // Imported/fully-qualified host class (`import demo.Test; Test.class`).
        Class<?> hostClass = interpreter.resolveHostClass(typeName);
        if (hostClass != null) {
            return arrayDims > 0 ? ArrayFactory.getArrayClass(hostClass, arrayDims) : hostClass;
        }
        throw new RuntimeException("Cannot resolve type '" + typeName + "' in class literal");
    }

    @Override
    public Object visitAnnotation(Annotation node) {
        return ReflectionAnnotations.toValue(node, interpreter.getCurrentEnv().getCurrentClass(), interpreter);
    }

    @Override
    public Object visitLambdaExpression(LambdaExpression node) {
        return invocationEvaluator.lambda(node);
    }

    @Override
    public Object visitMethodReferenceExpression(MethodReferenceExpression node) {
        return invocationEvaluator.reference(node);
    }

    @Override
    public Object visitParenthesizedExpression(ParenthesizedExpression node) {
        return node.getExpression().accept(this);
    }

    @Override
    public Object visitSwitchExpression(SwitchExpression node) {
        return switchMatcher.evaluate(node);
    }
}
