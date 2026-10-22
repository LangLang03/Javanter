package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.Annotation;
import cn.langlang.javanter.ast.misc.CaseLabel;
import cn.langlang.javanter.ast.misc.EnumConstant;
import cn.langlang.javanter.ast.statement.BlockStatement;
import cn.langlang.javanter.ast.statement.LocalVariableDeclaration;
import cn.langlang.javanter.ast.statement.LocalClassDeclarationStatement;
import cn.langlang.javanter.ast.statement.YieldStatement;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.AccessController;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.exception.ReturnException;
import cn.langlang.javanter.runtime.exception.YieldException;
import cn.langlang.javanter.lexer.TokenType;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.*;
import cn.langlang.javanter.runtime.nativesupport.StandardLibrary;
import cn.langlang.javanter.runtime.nativesupport.StaticImportRegistry;
import cn.langlang.javanter.runtime.nativesupport.TypeRegistry;
import java.util.*;
import java.util.function.Function;
import java.lang.reflect.Constructor;

public class ExpressionEvaluator extends AbstractASTVisitor<Object> {
    private final Interpreter interpreter;
    private final TypeRegistry typeRegistry;
    private final TypeCoercion typeCoercion;
    private final InvocationEvaluator invocationEvaluator;
    private final FieldAccessEvaluator fieldAccessEvaluator;
    
    public ExpressionEvaluator(Interpreter interpreter) {
        this.interpreter = interpreter;
        this.typeRegistry = new TypeRegistry();
        this.typeCoercion = new TypeCoercion(interpreter, typeRegistry);
        this.invocationEvaluator = new InvocationEvaluator(this::eval, interpreter, typeRegistry);
        this.fieldAccessEvaluator = new FieldAccessEvaluator(this::eval, interpreter, typeRegistry);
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
        String name = node.getName();
        
        ScriptClass currentClass = interpreter.getCurrentEnv().getCurrentClass();
        while (currentClass != null) {
            ScriptField field = currentClass.getField(name);
            if (field != null && field.isStatic()) {
                interpreter.initializeClass(currentClass);
                String fieldKey = currentClass.getName() + "." + name;
                if (interpreter.getGlobalEnv().hasVariable(fieldKey)) {
                    return interpreter.getGlobalEnv().getVariable(fieldKey);
                }
            }
            currentClass = currentClass.getEnclosingClass();
        }
        
        if (interpreter.getCurrentEnv().hasVariable(name)) {
            return interpreter.getCurrentEnv().getVariable(name);
        }
        
        if (interpreter.getCurrentEnv().hasClass(name)) {
            return interpreter.getCurrentEnv().getClass(name);
        }
        
        RuntimeObject thisObj = interpreter.getCurrentEnv().getThisObject();
        if (thisObj != null && thisObj.hasField(name)) {
            return thisObj.getField(name);
        }
        
        Object staticImport = interpreter.getStdLib().resolveStaticImport(name);
        if (staticImport != null) {
            return staticImport;
        }
        
        throw new RuntimeException("Cannot resolve symbol: '" + name + "'");
    }
    
    @Override
    public Object visitBinaryExpression(BinaryExpression node) {
        Object left = node.getLeft().accept(this);
        
        if (node.getOperator() == TokenType.AND) {
            if (!interpreter.toBoolean(left)) return false;
            return interpreter.toBoolean(node.getRight().accept(this));
        }
        
        if (node.getOperator() == TokenType.OR) {
            if (interpreter.toBoolean(left)) return true;
            return interpreter.toBoolean(node.getRight().accept(this));
        }
        
        Object right = node.getRight().accept(this);
        
        return Operators.evaluateBinaryOperator(node.getOperator(), left, right);
    }
    
    @Override
    public Object visitUnaryExpression(UnaryExpression node) {
        Object operand = node.getOperand().accept(this);
        
        switch (node.getOperator()) {
            case MINUS:
                if (operand instanceof Number || operand instanceof Character) {
                    return cn.langlang.javanter.runtime.NumericUtils.negate(operand);
                }
                throw new RuntimeException("Cannot apply unary minus to non-numeric type: " + operand.getClass().getName());
            case PLUS:
                return operand;
            case NOT:
                return !interpreter.toBoolean(operand);
            case TILDE:
                if (operand instanceof Number || operand instanceof Character) {
                    return cn.langlang.javanter.runtime.NumericUtils.bitwiseNot(operand);
                }
                throw new RuntimeException("Cannot apply bitwise complement to non-integer type: " + operand.getClass().getName());
            case PLUSPLUS:
                if (node.isPrefix()) {
                    Object newValue = Operators.increment(operand);
                    assignToTarget(node.getOperand(), newValue);
                    return newValue;
                } else {
                    Object oldValue = operand;
                    assignToTarget(node.getOperand(), Operators.increment(operand));
                    return oldValue;
                }
            case MINUSMINUS:
                if (node.isPrefix()) {
                    Object newValue = Operators.decrement(operand);
                    assignToTarget(node.getOperand(), newValue);
                    return newValue;
                } else {
                    Object oldValue = operand;
                    assignToTarget(node.getOperand(), Operators.decrement(operand));
                    return oldValue;
                }
            default:
                throw new RuntimeException("Unknown unary operator: " + node.getOperator());
        }
    }
    
    private void assignToTarget(Expression target, Object value) {
        if (target instanceof IdentifierExpression) {
            String name = ((IdentifierExpression) target).getName();
            
            ScriptClass currentClass = interpreter.getCurrentEnv().getCurrentClass();
            while (currentClass != null) {
                ScriptField field = currentClass.getField(name);
                if (field != null && field.isStatic()) {
                    String fieldKey = currentClass.getName() + "." + name;
                    interpreter.getGlobalEnv().defineVariable(fieldKey, value);
                    return;
                }
                currentClass = currentClass.getEnclosingClass();
            }
            
            // A bare identifier may refer to an instance field (e.g. `name = n;`
            // inside a constructor). Without this the value silently became a local
            // variable and the field stayed null.
            RuntimeObject thisObj = interpreter.getCurrentEnv().getThisObject();
            if (!interpreter.getCurrentEnv().hasVariable(name)
                    && thisObj != null && thisObj.hasField(name)) {
                thisObj.setField(name, value);
                return;
            }
            interpreter.getCurrentEnv().setVariable(name, value);
        } else if (target instanceof FieldAccessExpression) {
            FieldAccessExpression fieldAccess = (FieldAccessExpression) target;
            Object obj = fieldAccess.getTarget().accept(this);
            if (obj instanceof RuntimeObject) {
                ((RuntimeObject) obj).setField(fieldAccess.getFieldName(), value);
            } else if (obj instanceof ScriptClass) {
                ScriptClass scriptClass = (ScriptClass) obj;
                String fieldKey = scriptClass.getName() + "." + fieldAccess.getFieldName();
                interpreter.getGlobalEnv().defineVariable(fieldKey, value);
            }
        } else if (target instanceof ArrayAccessExpression) {
            ArrayAccessExpression arrayAccess = (ArrayAccessExpression) target;
            Object array = arrayAccess.getArray().accept(this);
            Object index = arrayAccess.getIndex().accept(this);
            int idx = interpreter.toInt(index);
            if (array instanceof Object[]) {
                ((Object[]) array)[idx] = value;
            } else if (array instanceof int[]) {
                ((int[]) array)[idx] = interpreter.toInt(value);
            } else if (array instanceof long[]) {
                ((long[]) array)[idx] = interpreter.toLong(value);
            } else if (array instanceof double[]) {
                ((double[]) array)[idx] = interpreter.toDouble(value);
            } else if (array instanceof float[]) {
                ((float[]) array)[idx] = interpreter.toFloat(value);
            } else if (array instanceof boolean[]) {
                ((boolean[]) array)[idx] = interpreter.toBoolean(value);
            } else if (array instanceof char[]) {
                ((char[]) array)[idx] = interpreter.toChar(value);
            } else if (array instanceof byte[]) {
                ((byte[]) array)[idx] = interpreter.toByte(value);
            } else if (array instanceof short[]) {
                ((short[]) array)[idx] = interpreter.toShort(value);
            }
        }
    }
    
    @Override
    public Object visitTernaryExpression(TernaryExpression node) {
        Object condition = node.getCondition().accept(this);
        if (interpreter.toBoolean(condition)) {
            return node.getTrueExpression().accept(this);
        } else {
            return node.getFalseExpression().accept(this);
        }
    }
    
    @Override
    public Object visitAssignmentExpression(AssignmentExpression node) {
        Object value = node.getValue().accept(this);
        
        if (node.getOperator() != TokenType.ASSIGN) {
            Object oldValue = node.getTarget().accept(this);
            value = Operators.evaluateCompoundAssignment(node.getOperator(), oldValue, value);
        }
        
        assignToTarget(node.getTarget(), value);
        return value;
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
        Object array = node.getArray().accept(this);
        Object index = node.getIndex().accept(this);
        
        if (array == null) {
            throw new RuntimeException("Cannot access array element on null");
        }
        
        int idx = interpreter.toInt(index);
        
        if (array instanceof Object[]) {
            Object[] arr = (Object[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof int[]) {
            int[] arr = (int[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof long[]) {
            long[] arr = (long[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof double[]) {
            double[] arr = (double[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof float[]) {
            float[] arr = (float[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof boolean[]) {
            boolean[] arr = (boolean[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof char[]) {
            char[] arr = (char[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof byte[]) {
            byte[] arr = (byte[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        } else if (array instanceof short[]) {
            short[] arr = (short[]) array;
            if (idx < 0 || idx >= arr.length) {
                throw new RuntimeException("Array index out of bounds: " + idx + " (array length: " + arr.length + ")");
            }
            return arr[idx];
        }
        
        throw new RuntimeException("Cannot access array element on non-array type");
    }
    
    @Override
    public Object visitNewObjectExpression(NewObjectExpression node) {
        List<ASTNode> anonymousClassBody = node.getAnonymousClassBody();
        
        if (anonymousClassBody != null && !anonymousClassBody.isEmpty()) {
            return AnonymousClassFactory.create(node, interpreter, interpreter::evaluateExpression);
        }
        
        ScriptClass scriptClass = interpreter.resolveClass(node.getType());
        List<Object> args = convertArgs(node.getArguments());
        
        if (scriptClass == null) {
            return interpreter.getStdLib().createObject(node.getType().getName(), args);
        }
        
        return instantiateScriptObject(scriptClass, args);
    }

    /** Creates an instance of {@code scriptClass} following Java construction order. */
    /** Object construction entry used by reflection APIs (mirrors {@code new}). */
    public RuntimeObject instantiateObject(ScriptClass scriptClass, List<Object> args) {
        return instantiateScriptObject(scriptClass,
                args != null ? args : Collections.emptyList());
    }

    private RuntimeObject instantiateScriptObject(ScriptClass scriptClass, List<Object> args) {
        RuntimeObject instance = new RuntimeObject(scriptClass);
        ScriptMethod constructor = interpreter.findConstructor(scriptClass, args);
        if (constructor != null) {
            construct(scriptClass, instance, constructor, args);
        } else {
            constructSuperChain(scriptClass.getSuperClass(), instance, Collections.emptyList());
            interpreter.initializeDeclaredFields(scriptClass, instance);
            interpreter.runDeclaredInstanceInitializers(scriptClass, instance);
        }
        return instance;
    }

    /**
     * Constructs one level of the class hierarchy:
     * explicit {@code this(...)}/{@code super(...)} invocation, then field
     * initializers/instance initializer blocks of this class, then the body.
     */
    private void construct(ScriptClass cls, RuntimeObject instance, ScriptMethod constructor,
                           List<Object> args) {
        ExplicitConstructorCall explicit = explicitConstructorCall(constructor);

        if (explicit != null && explicit.thisCall) {
            List<Object> delegatedArgs = evaluateConstructorArguments(instance, constructor, args,
                    explicit.arguments);
            ScriptMethod delegated = interpreter.findConstructor(cls, delegatedArgs);
            if (delegated == null) {
                throw new RuntimeException("No matching constructor for this(...) in " + cls.getName());
            }
            construct(cls, instance, delegated, delegatedArgs);
            if (constructor.getNativeImplementation() != null) {
                interpreter.invokeMethod(instance, constructor, args);
            } else {
                interpreter.executeConstructorBody(instance, constructor, args, true);
            }
            return;
        }

        if (explicit != null) {
            List<Object> superArgs = evaluateConstructorArguments(instance, constructor, args,
                    explicit.arguments);
            constructSuperChain(cls.getSuperClass(), instance, superArgs);
        } else {
            constructSuperChain(cls.getSuperClass(), instance, Collections.emptyList());
        }

        interpreter.initializeDeclaredFields(cls, instance);
        interpreter.runDeclaredInstanceInitializers(cls, instance);
        if (constructor.getNativeImplementation() != null) {
            // Native constructors (e.g. @AllArgsConstructor, generated record
            // canonical constructor) perform their own field assignment.
            interpreter.invokeMethod(instance, constructor, args);
        } else {
            interpreter.executeConstructorBody(instance, constructor, args, explicit != null);
        }
    }

    private void constructSuperChain(ScriptClass superClass, RuntimeObject instance,
                                     List<Object> args) {
        if (superClass == null) {
            return;
        }
        List<Object> usedArgs = args != null ? args : Collections.emptyList();
        ScriptMethod constructor = interpreter.findConstructor(superClass, usedArgs);
        if (constructor == null && !usedArgs.isEmpty()) {
            usedArgs = Collections.emptyList();
            constructor = interpreter.findConstructor(superClass, usedArgs);
        }
        if (constructor != null) {
            construct(superClass, instance, constructor, usedArgs);
        } else {
            constructSuperChain(superClass.getSuperClass(), instance, Collections.emptyList());
            interpreter.initializeDeclaredFields(superClass, instance);
            interpreter.runDeclaredInstanceInitializers(superClass, instance);
        }
    }

    /** Leading explicit constructor invocation: {@code this(...)} or {@code super(...)}. */
    private ExplicitConstructorCall explicitConstructorCall(ScriptMethod constructor) {
        cn.langlang.javanter.ast.statement.BlockStatement body = constructor.getBody();
        if (body == null || body.getStatements().isEmpty()) {
            return null;
        }
        cn.langlang.javanter.ast.statement.Statement first = body.getStatements().get(0);
        if (!(first instanceof cn.langlang.javanter.ast.statement.ExpressionStatement)) {
            return null;
        }
        Expression expression =
                ((cn.langlang.javanter.ast.statement.ExpressionStatement) first).getExpression();
        if (!(expression instanceof MethodInvocationExpression)) {
            return null;
        }
        MethodInvocationExpression invocation = (MethodInvocationExpression) expression;
        String name = invocation.getMethodName();
        if (!"this".equals(name) && !"super".equals(name)) {
            return null;
        }
        return new ExplicitConstructorCall("this".equals(name), invocation.getArguments());
    }

    private List<Object> evaluateConstructorArguments(RuntimeObject instance,
                                                      ScriptMethod constructor,
                                                      List<Object> args,
                                                      List<Expression> expressions) {
        Environment previous = interpreter.pushMethodEnvironment(instance, constructor, args);
        try {
            List<Object> values = new ArrayList<>();
            for (Expression expression : expressions) {
                values.add(expression.accept(this));
            }
            return values;
        } finally {
            interpreter.popMethodEnvironment(previous);
        }
    }

    private static final class ExplicitConstructorCall {
        final boolean thisCall;
        final List<Expression> arguments;

        ExplicitConstructorCall(boolean thisCall, List<Expression> arguments) {
            this.thisCall = thisCall;
            this.arguments = arguments;
        }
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
            dims[i] = interpreter.toInt(dimensions.get(i).accept(this));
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
                result = typeCoercion.checkArrayInstance(value, typeName);
            } else {
                Class<?> typeClass = typeRegistry.getClassLiteral(typeName);
                if (typeClass != null) {
                    result = typeClass.isInstance(value)
                            || (value instanceof ScriptClass
                                && (typeClass == Class.class || typeClass == Object.class));
                } else {
                    result = typeRegistry.isInstance(value, typeName);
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
        
        try {
            return Class.forName(typeName.contains(".") ? typeName : "java.lang." + typeName);
        } catch (ClassNotFoundException e) {
            return interpreter.resolveClass(type);
        }
    }
    
    @Override
    public Object visitLambdaExpression(LambdaExpression node) {
        return new LambdaObject(node, interpreter.getCurrentEnv());
    }
    
    @Override
    public Object visitMethodReferenceExpression(MethodReferenceExpression node) {
        return new MethodReferenceObject(node, interpreter.getCurrentEnv());
    }
    
    @Override
    public Object visitParenthesizedExpression(ParenthesizedExpression node) {
        return node.getExpression().accept(this);
    }
    
    @Override
    public Object visitTypeParameter(cn.langlang.javanter.ast.type.TypeParameter node) {
        return null;
    }
    
    @Override
    public Object visitTypeArgument(cn.langlang.javanter.ast.type.TypeArgument node) {
        return null;
    }
    
    @Override
    public Object visitAnnotation(Annotation node) {
        return null;
    }
    
    @Override
    public Object visitEnumConstant(EnumConstant node) {
        return null;
    }
    
    @Override
    public Object visitSwitchExpression(SwitchExpression node) {
        Object selectorValue = node.getSelector().accept(this);
        
        interpreter.getStatementExecutor().setInSwitchExpression(true);
        try {
            for (SwitchExpression.SwitchCase switchCase : node.getCases()) {
                boolean matched = false;
                
                for (CaseLabel label : switchCase.getLabels()) {
                    if (label.isDefault()) {
                        matched = true;
                        break;
                    }
                    
                    for (Expression caseValue : label.getValues()) {
                        Object caseVal = caseValue.accept(this);
                        if (isSwitchMatch(selectorValue, caseVal)) {
                            matched = true;
                            break;
                        }
                    }
                    if (matched) break;
                }
                
                if (matched) {
                    ASTNode body = switchCase.getBody();
                    if (body instanceof Expression) {
                        return ((Expression) body).accept(this);
                    } else if (body instanceof BlockStatement) {
                        try {
                            body.accept(interpreter.getStatementExecutor());
                        } catch (YieldException e) {
                            return e.getValue();
                        }
                        return null;
                    } else if (body != null) {
                        body.accept(interpreter.getStatementExecutor());
                    }
                    // A switch expression always yields at most one result: never
                    // continue executing subsequent case bodies after a match.
                    break;
                }
            }
        } finally {
            interpreter.getStatementExecutor().setInSwitchExpression(false);
        }
        
        return null;
    }
    
    private boolean isSwitchMatch(Object value, Object caseVal) {
        if (value == null && caseVal == null) return true;
        if (value == null || caseVal == null) return false;
        
        if (value instanceof String && caseVal instanceof String) {
            return value.equals(caseVal);
        }
        if (value instanceof Number && caseVal instanceof Number) {
            return Operators.compare(value, caseVal) == 0;
        }
        if (value instanceof Character && caseVal instanceof Character) {
            return value.equals(caseVal);
        }
        return Objects.equals(value, caseVal);
    }
    
    @Override
    public Object visitRecordDeclaration(RecordDeclaration node) {
        return interpreter.getDeclarationExecutor().visitRecordDeclaration(node);
    }
    
    @Override
    public Object visitYieldStatement(YieldStatement node) {
        return interpreter.getStatementExecutor().visitYieldStatement(node);
    }
    
    @Override
    public Object visitParameterDeclaration(ParameterDeclaration node) {
        return null;
    }
    
    @Override
    public Object visitLocalVariableDeclaration(LocalVariableDeclaration node) {
        for (LocalVariableDeclaration.VariableDeclarator declarator : node.getDeclarators()) {
            Object value = null;
            if (declarator.getInitializer() != null) {
                value = declarator.getInitializer().accept(this);
            }
            interpreter.getCurrentEnv().defineVariable(declarator.getName(), value);
        }
        return null;
    }
    
    private List<Object> convertArgs(List<Expression> expressions) {
        List<Object> args = new ArrayList<>();
        for (Expression expr : expressions) {
            args.add(expr.accept(this));
        }
        return args;
    }
    
    @Override
    public Object visitLocalClassDeclarationStatement(LocalClassDeclarationStatement node) {
        return node.getClassDeclaration().accept(interpreter.getDeclarationExecutor());
    }
    
    // Access-control logic lives in AccessController (single source of truth);
    // these thin wrappers just bind it to the current environment.
    private void checkFieldAccess(ScriptField field, ScriptClass targetClass) {
        AccessController.checkFieldAccess(field, targetClass, interpreter.getCurrentEnv());
    }
    
    private void checkMethodAccess(ScriptMethod method, ScriptClass targetClass) {
        AccessController.checkMethodAccess(method, targetClass, interpreter.getCurrentEnv());
    }
}
