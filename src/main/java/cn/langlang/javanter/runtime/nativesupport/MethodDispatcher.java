package cn.langlang.javanter.runtime.nativesupport;

import java.util.List;

/**
 * Host-method dispatch contract used by {@link LambdaSupport}.
 *
 * <p>Having lambda code depend on this interface (instead of the concrete
 * {@link StandardLibrary}) breaks the {@code StandardLibrary <-> LambdaSupport}
 * class cycle that the God-Class split initially introduced.</p>
 */
@FunctionalInterface
interface MethodDispatcher {
    Object invokeMethod(Object target, String methodName, List<Object> args);
}
