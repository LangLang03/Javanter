package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ExecutionEngine;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Router for reflection-value and script-reflection handle dispatch: host
 * {@code Class} handles go to {@link HostClassDispatcher}, host
 * {@code Method}/{@code Field}/{@code Constructor} handles to
 * {@link HostMemberDispatcher}, and script handles to {@link ScriptClassReflector} /
 * {@link ScriptMemberReflector}.
 */
class ReflectionMemberDispatcher {
    private final ScriptClassReflector scriptClassReflector;
    private final ScriptMemberReflector scriptMemberReflector;
    private final HostClassDispatcher hostClass;
    private final HostMemberDispatcher hostMember;

    ReflectionMemberDispatcher(ExecutionEngine interpreter, LambdaSupport lambdaSupport) {
        this.scriptClassReflector = new ScriptClassReflector(interpreter);
        this.scriptMemberReflector = new ScriptMemberReflector(interpreter);
        this.hostClass = new HostClassDispatcher(interpreter, lambdaSupport);
        this.hostMember = new HostMemberDispatcher(interpreter, lambdaSupport);
    }

    Object invokeScriptClassMethod(ScriptClass scriptClass, String methodName, List<Object> args) {
        return scriptClassReflector.invokeScriptClassMethod(scriptClass, methodName, args);
    }

    Object invokeScriptMethodMethod(ScriptMethod scriptMethod, String methodName, List<Object> args) {
        return scriptMemberReflector.invokeScriptMethodMethod(scriptMethod, methodName, args);
    }

    Object invokeScriptFieldMethod(ScriptField scriptField, String methodName, List<Object> args) {
        return scriptMemberReflector.invokeScriptFieldMethod(scriptField, methodName, args);
    }

    Object invokeClassMethod(Class<?> clazz, String methodName, List<Object> args) {
        return hostClass.invokeClassMethod(clazz, methodName, args);
    }

    Object invokeReflectionMethod(Method method, String methodName, List<Object> args) {
        return hostMember.invokeReflectionMethod(method, methodName, args);
    }

    Object invokeFieldMethod(Field field, String methodName, List<Object> args) {
        return hostMember.invokeFieldMethod(field, methodName, args);
    }

    Object invokeConstructorMethod(Constructor<?> constructor, String methodName, List<Object> args) {
        return hostMember.invokeConstructorMethod(constructor, methodName, args);
    }
}
