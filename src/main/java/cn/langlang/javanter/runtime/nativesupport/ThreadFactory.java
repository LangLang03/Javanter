package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.LambdaObject;
import cn.langlang.javanter.runtime.model.MethodReferenceObject;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.*;

/**
 * Factory for host threads driven by script lambdas / method references / runnable
 * objects. Extracted from the former {@code StandardLibrary} God Class.
 */
class ThreadFactory {
    private final ExecutionEngine interpreter;
    private final LambdaSupport lambdaSupport;

    ThreadFactory(ExecutionEngine interpreter, LambdaSupport lambdaSupport) {
        this.interpreter = interpreter;
        this.lambdaSupport = lambdaSupport;
    }

    Thread create(List<Object> args) {
        if (args.isEmpty()) {
            return new Thread();
        }
        
        Object target = args.get(0);
        
        if (target instanceof LambdaObject) {
            LambdaObject lambda = (LambdaObject) target;
            Environment capturedEnv = interpreter.getCurrentEnv();
            ScriptClass capturedClass = capturedEnv != null ? capturedEnv.getCurrentClass() : null;
            Runnable runnable = () -> {
                // ThreadLocal state is not inherited by new threads.
                RuntimeObject.setCurrentContext(interpreter);
                Environment threadEnv = new Environment(interpreter.getGlobalEnv());
                if (capturedClass != null) {
                    threadEnv.setCurrentClass(capturedClass);
                }
                interpreter.setCurrentEnv(threadEnv);
                try {
                    lambdaSupport.invoke(lambda, new ArrayList<>());
                } finally {
                    interpreter.setCurrentEnv(capturedEnv);
                }
            };
            return new Thread(runnable);
        }
        
        if (target instanceof MethodReferenceObject) {
            MethodReferenceObject methodRef = (MethodReferenceObject) target;
            Environment capturedEnv = interpreter.getCurrentEnv();
            ScriptClass capturedClass = capturedEnv != null ? capturedEnv.getCurrentClass() : null;
            Runnable runnable = () -> {
                // ThreadLocal state is not inherited by new threads.
                RuntimeObject.setCurrentContext(interpreter);
                Environment threadEnv = new Environment(interpreter.getGlobalEnv());
                if (capturedClass != null) {
                    threadEnv.setCurrentClass(capturedClass);
                }
                interpreter.setCurrentEnv(threadEnv);
                try {
                    lambdaSupport.invokeMethodReference(methodRef, new ArrayList<>());
                } finally {
                    interpreter.setCurrentEnv(capturedEnv);
                }
            };
            return new Thread(runnable);
        }
        
        if (target instanceof RuntimeObject) {
            RuntimeObject obj = (RuntimeObject) target;
            ScriptMethod runMethod = obj.getScriptClass().getMethod("run", new ArrayList<>());
            if (runMethod != null) {
                Environment capturedEnv = interpreter.getCurrentEnv();
                ScriptClass capturedClass = capturedEnv != null ? capturedEnv.getCurrentClass() : null;
                Runnable runnable = () -> {
                    Environment threadEnv = new Environment(interpreter.getGlobalEnv());
                    if (capturedClass != null) {
                        threadEnv.setCurrentClass(capturedClass);
                    }
                    threadEnv.setThisObject(null);
                    
                    for (Map.Entry<String, Object> entry : obj.getCapturedVariables().entrySet()) {
                        threadEnv.defineVariable(entry.getKey(), entry.getValue());
                    }
                    
                    interpreter.setCurrentEnv(threadEnv);
                    try {
                        interpreter.invokeMethod(obj, runMethod, new ArrayList<>());
                    } catch (InterpreterException e) {
                        System.err.println(e.getFullStackTrace());
                    } catch (Exception e) {
                        e.printStackTrace();
                    } finally {
                        interpreter.setCurrentEnv(capturedEnv);
                    }
                };
                return new Thread(runnable);
            }
        }
        
        if (target instanceof Runnable) {
            return new Thread((Runnable) target);
        }
        
        return new Thread();
    }
    
}
