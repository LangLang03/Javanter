package cn.langlang.javanter.runtime.nativesupport;

import java.lang.reflect.*;
import java.util.*;

/**
 * Creates host Java objects through reflection (constructor resolution + argument
 * conversion). Extracted from the former {@code StandardLibrary} God Class.
 */
class HostObjectFactory {
    private final LambdaSupport lambdaSupport;

    HostObjectFactory(LambdaSupport lambdaSupport) {
        this.lambdaSupport = lambdaSupport;
    }

    Object createByReflection(Class<?> clazz, List<Object> args) {
        List<Object> effectiveArgs = args != null ? args : new ArrayList<>();
        Constructor<?> constructor = ReflectionMatcher.findBestConstructor(clazz, effectiveArgs);
        if (constructor != null) {
            return ReflectionInvoker.invokeConstructor(constructor, effectiveArgs,
                    lambdaSupport.argumentConverter());
        }
        throw new RuntimeException("No matching constructor for class '" + clazz.getName()
                + "' with " + effectiveArgs.size() + " argument(s)");
    }
}
