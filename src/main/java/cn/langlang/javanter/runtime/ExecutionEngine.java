package cn.langlang.javanter.runtime;

import cn.langlang.javanter.runtime.model.RuntimeObject;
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
    void initializeFields(ScriptClass scriptClass, RuntimeObject instance);

    void runInstanceInitializers(ScriptClass scriptClass, RuntimeObject instance);

    ScriptMethod findConstructor(ScriptClass scriptClass, List<Object> args);

    /** Initializes (static initializers included) and constructs a script object. */
    Object instantiate(ScriptClass scriptClass, List<Object> args);

    void initializeClass(ScriptClass scriptClass);

    boolean toBoolean(Object value);
}
