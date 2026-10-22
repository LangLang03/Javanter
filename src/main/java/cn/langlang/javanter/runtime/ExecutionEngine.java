package cn.langlang.javanter.runtime;

import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.List;

/**
 * Execution engine SPI used by the standard-library bridge and runtime values.
 *
 * <p>The {@code runtime} layer must not depend on the concrete interpreter
 * implementation. Components that need more than {@link ExecutionContext} (class
 * initialization/construction helpers and boolean coercion) depend on this interface
 * instead; the interpreter implements it.</p>
 */
public interface ExecutionEngine extends ExecutionContext {
    ScriptMethod findConstructor(ScriptClass scriptClass, List<Object> args);

    /** Initializes (static initializers included) and constructs a script object. */
    Object instantiate(ScriptClass scriptClass, List<Object> args);

    void initializeClass(ScriptClass scriptClass);

    boolean toBoolean(Object value);

    /**
     * Executes a method reference (constructor reference, static reference, bound or
     * unbound instance reference) through the engine's single implementation, so that
     * a reference value invoked directly and one converted to a host functional
     * interface behave identically.
     */
    Object invokeMethodReference(
            cn.langlang.javanter.ast.expression.MethodReferenceExpression methodRef,
            java.util.List<Object> args);
}
