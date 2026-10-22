package cn.langlang.javanter.interpreter.evaluator;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.misc.CatchClause;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.model.*;
import java.lang.reflect.Constructor;
import java.util.*;
import java.util.function.Function;

/**
 * Synthesises anonymous class instances from a {@link NewObjectExpression}.
 *
 * <p>This was extracted from {@code ExpressionEvaluator} (a God Class): anonymous
 * class creation, method-body/interface adaptation, captured-variable analysis and
 * host-object wiring are their own concern and do not belong in expression
 * evaluation.</p>
 */
final class AnonymousClassFactory {
    private AnonymousClassFactory() {}

    /**
     * Creates an instance of an anonymous class (including interface and host-class
     * backed variants, captured variables and implicit host object wiring).
     *
     * @param expressionEvaluator callback used to evaluate constructor arguments in
     *                            the caller's evaluator context
     */
    public static Object create(NewObjectExpression node, Interpreter interpreter,
                                Function<Expression, Object> expressionEvaluator) {
        Type baseType = node.getType();
        List<ASTNode> anonymousClassBody = node.getAnonymousClassBody();
        
        ScriptClass baseClass = interpreter.resolveClass(baseType);
        ScriptClass superClass = null;
        Class<?> hostSuperClass = null;
        List<ScriptClass> interfaces = new ArrayList<>();
        
        if (baseClass != null) {
            if (baseClass.getAstNode() instanceof InterfaceDeclaration) {
                interfaces.add(baseClass);
            } else {
                superClass = baseClass;
            }
        } else {
            String typeName = baseType.getName();
            if (typeName.equals("Runnable") || typeName.equals("java.lang.Runnable")) {
                ScriptClass runnableInterface = createRunnableInterface();
                interfaces.add(runnableInterface);
            } else if (typeName.equals("Thread") || typeName.equals("java.lang.Thread")) {
                superClass = createClassFromJavaClass(Thread.class);
                hostSuperClass = Thread.class;
            } else {
                try {
                    String fullClassName = typeName;
                    if (!typeName.contains(".")) {
                        fullClassName = "java.lang." + typeName;
                    }
                    Class<?> clazz = Class.forName(fullClassName);
                    if (clazz.isInterface()) {
                        ScriptClass iface = createInterfaceFromClass(clazz);
                        interfaces.add(iface);
                    } else {
                        superClass = createClassFromJavaClass(clazz);
                        hostSuperClass = clazz;
                    }
                } catch (ClassNotFoundException e) {
                    throw new RuntimeException("Cannot resolve type for anonymous class: " + typeName);
                }
            }
        }
        
        String anonymousClassName = "AnonymousClass_" + System.nanoTime();
        ScriptClass anonymousClass = new ScriptClass(
            anonymousClassName, anonymousClassName, 0, 
            superClass, interfaces, null
        );
        
        ScriptClass enclosingClass = interpreter.getCurrentEnv().getCurrentClass();
        if (enclosingClass != null) {
            anonymousClass.setEnclosingClass(enclosingClass);
        }
        
        for (ASTNode member : anonymousClassBody) {
            if (member instanceof FieldDeclaration) {
                FieldDeclaration field = (FieldDeclaration) member;
                ScriptField scriptField = new ScriptField(
                    field.getName(), field.getModifiers(), field.getType(),
                    field.getInitializer(), anonymousClass, field.getAnnotations()
                );
                anonymousClass.addField(scriptField);
            } else if (member instanceof MethodDeclaration) {
                MethodDeclaration method = (MethodDeclaration) member;
                ScriptMethod scriptMethod = new ScriptMethod(
                    method.getName(), method.getModifiers(), method.getReturnType(),
                    method.getParameters(), method.isVarArgs(), method.getBody(),
                    anonymousClass, false, method.isDefault(), method.getAnnotations()
                );
                scriptMethod.setExceptionTypes(method.getExceptionTypes());
                anonymousClass.addMethod(scriptMethod);
            } else if (member instanceof ConstructorDeclaration) {
                ConstructorDeclaration constructor = (ConstructorDeclaration) member;
                ScriptMethod scriptMethod = new ScriptMethod(
                    constructor.getName(), constructor.getModifiers(), null,
                    constructor.getParameters(), false, constructor.getBody(),
                    anonymousClass, true, false, constructor.getAnnotations()
                );
                scriptMethod.setExceptionTypes(constructor.getExceptionTypes());
                anonymousClass.addConstructor(scriptMethod);
            } else if (member instanceof InitializerBlock) {
                InitializerBlock init = (InitializerBlock) member;
                if (init.isStatic()) {
                    anonymousClass.addStaticInitializer(init);
                } else {
                    anonymousClass.addInstanceInitializer(init);
                }
            }
        }
        
        interpreter.getGlobalEnv().defineClass(anonymousClassName, anonymousClass);
        interpreter.getLoadedClasses().put(anonymousClassName, anonymousClass);
        
        RuntimeObject instance = new RuntimeObject(anonymousClass);
        
        Set<String> localVariables = new HashSet<>();
        for (ASTNode member : anonymousClassBody) {
            if (member instanceof MethodDeclaration) {
                MethodDeclaration method = (MethodDeclaration) member;
                for (ParameterDeclaration param : method.getParameters()) {
                    localVariables.add(param.getName());
                }
            } else if (member instanceof ConstructorDeclaration) {
                ConstructorDeclaration constructor = (ConstructorDeclaration) member;
                for (ParameterDeclaration param : constructor.getParameters()) {
                    localVariables.add(param.getName());
                }
            }
        }
        
        Set<String> usedVariables = new HashSet<>();
        for (ASTNode member : anonymousClassBody) {
            collectUsedVariables(member, usedVariables);
        }
        
        for (String varName : usedVariables) {
            if (!localVariables.contains(varName) && interpreter.getCurrentEnv().hasVariable(varName)) {
                Object value = interpreter.getCurrentEnv().getVariable(varName);
                instance.setCapturedVariable(varName, value);
            }
        }
        
        interpreter.initializeFields(anonymousClass, instance);
        
        interpreter.runInstanceInitializers(anonymousClass, instance);
        
        List<Object> args = new ArrayList<>();
        for (Expression arg : node.getArguments()) {
            args.add(expressionEvaluator.apply(arg));
        }
        
        ScriptMethod constructor = interpreter.findConstructor(anonymousClass, args);
        if (constructor != null) {
            interpreter.invokeMethod(instance, constructor, args);
        } else if (superClass != null) {
            constructor = interpreter.findConstructor(superClass, args);
            if (constructor != null) {
                interpreter.invokeMethod(instance, constructor, args);
            }
        }

        if (hostSuperClass != null) {
            Object hostObject = createAnonymousHostObject(hostSuperClass, instance, anonymousClass,
                    args, interpreter);
            if (hostObject != null) {
                instance.setHostObject(hostObject);
            }
        }
        
        return instance;
    }

    /**
     * Builds the host superclass instance backing an anonymous subclass of a host
     * class (currently Thread: the host thread runs the script {@code run()} method).
     */
    private static Object createAnonymousHostObject(Class<?> hostClass, RuntimeObject instance,
                                                    ScriptClass anonymousClass, List<Object> args,
                                                    Interpreter interpreter) {
        if (Thread.class.isAssignableFrom(hostClass)) {
            ScriptMethod runMethod = anonymousClass.getMethod("run", Collections.emptyList());
            Thread thread = new Thread(() -> {
                RuntimeObject.setCurrentContext(interpreter);
                if (runMethod != null) {
                    try {
                        interpreter.invokeMethod(instance, runMethod, new ArrayList<>());
                    } catch (RuntimeException e) {
                        e.printStackTrace();
                    }
                }
            });
            for (Object arg : args) {
                if (arg instanceof String) {
                    thread.setName((String) arg);
                    break;
                }
            }
            return thread;
        }
        Constructor<?> hostConstructor =
                cn.langlang.javanter.runtime.nativesupport.ReflectionInvoker
                        .findBestConstructor(hostClass, args);
        if (hostConstructor != null) {
            return cn.langlang.javanter.runtime.nativesupport.ReflectionInvoker
                    .invokeConstructor(hostConstructor, args);
        }
        return null;
    }
    
    private static void collectUsedVariables(ASTNode node, Set<String> variables) {
        if (node == null) return;
        
        if (node instanceof IdentifierExpression) {
            IdentifierExpression id = (IdentifierExpression) node;
            variables.add(id.getName());
        } else if (node instanceof BinaryExpression) {
            BinaryExpression binary = (BinaryExpression) node;
            collectUsedVariables(binary.getLeft(), variables);
            collectUsedVariables(binary.getRight(), variables);
        } else if (node instanceof MethodInvocationExpression) {
            MethodInvocationExpression call = (MethodInvocationExpression) node;
            collectUsedVariables(call.getTarget(), variables);
            for (Expression arg : call.getArguments()) {
                collectUsedVariables(arg, variables);
            }
        } else if (node instanceof FieldAccessExpression) {
            FieldAccessExpression field = (FieldAccessExpression) node;
            collectUsedVariables(field.getTarget(), variables);
        } else if (node instanceof AssignmentExpression) {
            AssignmentExpression assign = (AssignmentExpression) node;
            collectUsedVariables(assign.getTarget(), variables);
            collectUsedVariables(assign.getValue(), variables);
        } else if (node instanceof LocalVariableDeclaration) {
            LocalVariableDeclaration varDecl = (LocalVariableDeclaration) node;
            for (LocalVariableDeclaration.VariableDeclarator declarator : varDecl.getDeclarators()) {
                if (declarator.getInitializer() != null) {
                    collectUsedVariables(declarator.getInitializer(), variables);
                }
            }
        } else if (node instanceof BlockStatement) {
            BlockStatement block = (BlockStatement) node;
            for (ASTNode stmt : block.getStatements()) {
                collectUsedVariables(stmt, variables);
            }
        } else if (node instanceof cn.langlang.javanter.ast.statement.IfStatement) {
            cn.langlang.javanter.ast.statement.IfStatement ifStmt = (cn.langlang.javanter.ast.statement.IfStatement) node;
            collectUsedVariables(ifStmt.getCondition(), variables);
            collectUsedVariables(ifStmt.getThenStatement(), variables);
            collectUsedVariables(ifStmt.getElseStatement(), variables);
        } else if (node instanceof cn.langlang.javanter.ast.statement.WhileStatement) {
            cn.langlang.javanter.ast.statement.WhileStatement whileStmt = (cn.langlang.javanter.ast.statement.WhileStatement) node;
            collectUsedVariables(whileStmt.getCondition(), variables);
            collectUsedVariables(whileStmt.getBody(), variables);
        } else if (node instanceof cn.langlang.javanter.ast.statement.ForStatement) {
            cn.langlang.javanter.ast.statement.ForStatement forStmt = (cn.langlang.javanter.ast.statement.ForStatement) node;
            for (ASTNode init : forStmt.getInits()) {
                collectUsedVariables(init, variables);
            }
            collectUsedVariables(forStmt.getCondition(), variables);
            for (Expression update : forStmt.getUpdates()) {
                collectUsedVariables(update, variables);
            }
            collectUsedVariables(forStmt.getBody(), variables);
        } else if (node instanceof cn.langlang.javanter.ast.statement.ReturnStatement) {
            cn.langlang.javanter.ast.statement.ReturnStatement ret = (cn.langlang.javanter.ast.statement.ReturnStatement) node;
            collectUsedVariables(ret.getExpression(), variables);
        } else if (node instanceof cn.langlang.javanter.ast.statement.ExpressionStatement) {
            cn.langlang.javanter.ast.statement.ExpressionStatement exprStmt = (cn.langlang.javanter.ast.statement.ExpressionStatement) node;
            collectUsedVariables(exprStmt.getExpression(), variables);
        } else if (node instanceof cn.langlang.javanter.ast.statement.TryStatement) {
            cn.langlang.javanter.ast.statement.TryStatement tryStmt = (cn.langlang.javanter.ast.statement.TryStatement) node;
            collectUsedVariables(tryStmt.getTryBlock(), variables);
            for (cn.langlang.javanter.ast.misc.CatchClause catchClause : tryStmt.getCatchClauses()) {
                collectUsedVariables(catchClause.getBody(), variables);
            }
            collectUsedVariables(tryStmt.getFinallyBlock(), variables);
        } else if (node instanceof cn.langlang.javanter.ast.statement.ThrowStatement) {
            cn.langlang.javanter.ast.statement.ThrowStatement throwStmt = (cn.langlang.javanter.ast.statement.ThrowStatement) node;
            collectUsedVariables(throwStmt.getExpression(), variables);
        } else if (node instanceof MethodDeclaration) {
            MethodDeclaration method = (MethodDeclaration) node;
            collectUsedVariables(method.getBody(), variables);
        } else if (node instanceof ConstructorDeclaration) {
            ConstructorDeclaration constructor = (ConstructorDeclaration) node;
            collectUsedVariables(constructor.getBody(), variables);
        } else if (node instanceof NewObjectExpression) {
            NewObjectExpression newObj = (NewObjectExpression) node;
            for (Expression arg : newObj.getArguments()) {
                collectUsedVariables(arg, variables);
            }
            if (newObj.getAnonymousClassBody() != null) {
                for (ASTNode member : newObj.getAnonymousClassBody()) {
                    collectUsedVariables(member, variables);
                }
            }
        } else if (node instanceof ArrayAccessExpression) {
            ArrayAccessExpression arrayAccess = (ArrayAccessExpression) node;
            collectUsedVariables(arrayAccess.getArray(), variables);
            collectUsedVariables(arrayAccess.getIndex(), variables);
        } else if (node instanceof NewArrayExpression) {
            NewArrayExpression arrayCreation = (NewArrayExpression) node;
            for (Expression dim : arrayCreation.getDimensions()) {
                collectUsedVariables(dim, variables);
            }
            if (arrayCreation.getInitializer() != null) {
                for (Expression elem : arrayCreation.getInitializer().getElements()) {
                    collectUsedVariables(elem, variables);
                }
            }
        } else if (node instanceof CastExpression) {
            CastExpression cast = (CastExpression) node;
            collectUsedVariables(cast.getExpression(), variables);
        } else if (node instanceof InstanceOfExpression) {
            InstanceOfExpression instanceOf = (InstanceOfExpression) node;
            collectUsedVariables(instanceOf.getExpression(), variables);
        } else if (node instanceof TernaryExpression) {
            TernaryExpression ternary = (TernaryExpression) node;
            collectUsedVariables(ternary.getCondition(), variables);
            collectUsedVariables(ternary.getTrueExpression(), variables);
            collectUsedVariables(ternary.getFalseExpression(), variables);
        } else if (node instanceof LambdaExpression) {
            LambdaExpression lambda = (LambdaExpression) node;
            collectUsedVariables(lambda.getBody(), variables);
        } else if (node instanceof cn.langlang.javanter.ast.statement.SynchronizedStatement) {
            cn.langlang.javanter.ast.statement.SynchronizedStatement sync = (cn.langlang.javanter.ast.statement.SynchronizedStatement) node;
            collectUsedVariables(sync.getLock(), variables);
            collectUsedVariables(sync.getBody(), variables);
        }
    }
    
    private static ScriptClass createRunnableInterface() {
        ScriptClass runnableInterface = new ScriptClass(
            "Runnable", "java.lang.Runnable", cn.langlang.javanter.ast.misc.Modifier.ABSTRACT | cn.langlang.javanter.ast.misc.Modifier.INTERFACE,
            null, new ArrayList<>(), null
        );
        
        List<ParameterDeclaration> params = new ArrayList<>();
        Type voidType = new Type(null, "void", new ArrayList<>(), 0, new ArrayList<>());
        ScriptMethod runMethod = new ScriptMethod(
            "run", cn.langlang.javanter.ast.misc.Modifier.PUBLIC | cn.langlang.javanter.ast.misc.Modifier.ABSTRACT, voidType,
            params, false, null, runnableInterface, false, false, new ArrayList<>()
        );
        runnableInterface.addMethod(runMethod);
        
        return runnableInterface;
    }
    
    private static ScriptClass createInterfaceFromClass(Class<?> clazz) {
        ScriptClass iface = new ScriptClass(
            clazz.getSimpleName(), clazz.getName(), cn.langlang.javanter.ast.misc.Modifier.INTERFACE,
            null, new ArrayList<>(), null
        );
        
        for (java.lang.reflect.Method method : clazz.getMethods()) {
            if (method.isDefault() || method.isSynthetic()) continue;
            
            List<ParameterDeclaration> params = new ArrayList<>();
            java.lang.reflect.Parameter[] reflectParams = method.getParameters();
            for (java.lang.reflect.Parameter param : reflectParams) {
                cn.langlang.javanter.ast.type.Type paramType = createTypeFromJavaType(param.getType());
                params.add(new ParameterDeclaration(null, 0, paramType, param.getName(), 
                    false, new ArrayList<>()));
            }
            
            cn.langlang.javanter.ast.type.Type returnType = createTypeFromJavaType(method.getReturnType());
            ScriptMethod scriptMethod = new ScriptMethod(
                method.getName(), cn.langlang.javanter.ast.misc.Modifier.PUBLIC | cn.langlang.javanter.ast.misc.Modifier.ABSTRACT, returnType,
                params, method.isVarArgs(), null, iface, false, false, new ArrayList<>()
            );
            iface.addMethod(scriptMethod);
        }
        
        return iface;
    }
    
    private static ScriptClass createClassFromJavaClass(Class<?> clazz) {
        ScriptClass scriptClass = new ScriptClass(
            clazz.getSimpleName(), clazz.getName(), 0,
            null, new ArrayList<>(), null
        );
        return scriptClass;
    }
    
    private static cn.langlang.javanter.ast.type.Type createTypeFromJavaType(Class<?> type) {
        String typeName;
        if (type.isPrimitive()) {
            typeName = type.getName();
        } else if (type.isArray()) {
            Class<?> componentType = type.getComponentType();
            cn.langlang.javanter.ast.type.Type component = createTypeFromJavaType(componentType);
            return new cn.langlang.javanter.ast.type.Type(null, component.getName(), 
                component.getTypeArguments(), component.getArrayDimensions() + 1, new ArrayList<>());
        } else {
            typeName = type.getSimpleName();
        }
        return new cn.langlang.javanter.ast.type.Type(null, typeName, new ArrayList<>(), 0, new ArrayList<>());
    }
    
}
