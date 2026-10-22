package cn.langlang.javanter.runtime;

import cn.langlang.javanter.runtime.exception.InterpreterException;
import cn.langlang.javanter.runtime.model.ScriptClass;

/**
 * Single implementation of the "can this thrown value be caught by this type?" rule.
 *
 * <p>This logic used to be spread over multiple classes with subtly different
 * semantics (constant table lookup, {@code Class.forName}, substring matching). All
 * of them now delegate here.</p>
 */
public final class ExceptionMatcher {
    private ExceptionMatcher() {}

    /**
     * Unwraps interpreter wrappers so matching is performed against the real cause.
     */
    public static Throwable unwrap(Throwable thrown) {
        if (thrown instanceof InterpreterException && thrown.getCause() != null) {
            return thrown.getCause();
        }
        return thrown;
    }

    /**
     * Tests whether {@code thrown} can be caught by a catch clause declaring
     * {@code typeName}.
     *
     * @param catchClass the script class registered for the catch type, or null when
     *                   the catch type is a host exception
     */
    public static boolean isCatchable(Throwable thrown, String typeName, ScriptClass catchClass) {
        if (thrown == null || typeName == null) {
            return false;
        }

        Throwable actualException = unwrap(thrown);

        if (actualException instanceof InterpreterException) {
            InterpreterException interpreterException = (InterpreterException) actualException;
            if (interpreterException.getExceptionClass() != null && catchClass != null
                    && catchClass.isAssignableFrom(interpreterException.getExceptionClass())) {
                return true;
            }
        }

        if (isExceptionTypeMatch(actualException.getClass(), typeName)) {
            return true;
        }

        // Script-defined exception classes.
        if (catchClass != null && actualException instanceof InterpreterException) {
            ScriptClass thrownClass = ((InterpreterException) actualException).getExceptionClass();
            return thrownClass != null && catchClass.isAssignableFrom(thrownClass);
        }

        return false;
    }

    /**
     * Name-based exception type check with a single, well-defined fallback:
     * exact simple name equality. Substring matching is deliberately not used because
     * it made e.g. a catch of "Point" swallow NullPointerException.
     */
    public static boolean isExceptionTypeMatch(Class<?> exceptionClass, String typeName) {
        if (exceptionClass == null || typeName == null) {
            return false;
        }
        if (ExceptionConstants.isAssignableFrom(typeName, exceptionClass)) {
            return true;
        }

        try {
            Class<?> catchType = cn.langlang.javanter.runtime.ClassLoading.loadClass(
                    typeName.contains(".") ? typeName : "java.lang." + typeName);
            return catchType.isAssignableFrom(exceptionClass);
        } catch (ClassNotFoundException ex) {
            return exceptionClass.getSimpleName().equals(typeName);
        }
    }
}
