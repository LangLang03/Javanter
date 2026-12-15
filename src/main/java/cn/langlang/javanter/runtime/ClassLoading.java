package cn.langlang.javanter.runtime;

/**
 * Host class loading for the interpreter.
 *
 * <p>All host-class lookups go through the current thread's context class loader so
 * that an explicit classpath ({@code -cp} on the CLI, or a user-supplied loader in an
 * embedding application) is honoured. Previously each call site used
 * {@code Class.forName}, which only sees the interpreter's own classpath.</p>
 */
public final class ClassLoading {
    private ClassLoading() {}

    /** Context class loader when available, otherwise the system class loader. */
    public static ClassLoader classLoader() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        return context != null ? context : ClassLoader.getSystemClassLoader();
    }

    public static Class<?> loadClass(String name) throws ClassNotFoundException {
        return Class.forName(name, false, classLoader());
    }

    /** Loads a class, returning {@code null} instead of throwing when unavailable. */
    public static Class<?> loadClassOrNull(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        try {
            return loadClass(name);
        } catch (ClassNotFoundException missing) {
            // Imports use source names (java.util.Map.Entry), loaders use binary names.
            // Avoid retrying package prefixes for ordinary unresolvable simple names.
            int dot = name.lastIndexOf('.');
            while (dot > 0 && Character.isUpperCase(name.charAt(name.lastIndexOf('.',dot-1)+1))) {
                name = name.substring(0,dot) + '$' + name.substring(dot+1);
                try { return loadClass(name); }
                catch (ClassNotFoundException e) { dot = name.lastIndexOf('.'); }
                catch (LinkageError | SecurityException e) { return null; }
            }
            return null;
        } catch (LinkageError | SecurityException e) {
            return null;
        }
    }
    private static final String[] COMMON_PACKAGES = {
        "java.lang.", "java.util.", "java.io.", "java.net.", "java.util.regex.",
        "java.util.stream.", "java.util.function.", "java.text.", "java.lang.reflect.",
        "java.nio.", "java.nio.file.", "java.math.", "java.time.",
        "java.util.concurrent.", "java.util.concurrent.atomic.", "java.util.concurrent.locks."
    };

    /**
     * Resolves a simple class name against the JDK packages the interpreter exposes.
     * Single implementation used by type-registry lookups and object creation.
     */
    public static Class<?> resolveCommonClass(String simpleName) {
        for (String pkg : COMMON_PACKAGES) {
            Class<?> loaded = loadClassOrNull(pkg + simpleName);
            if (loaded != null) {
                return loaded;
            }
        }
        return null;
    }

    /**
     * Resolves a host class by name for type positions: an imported class bound in the
     * environment, a fully-qualified name, or a simple JDK class name.
     */
    public static Class<?> resolveHostClass(String name,
                                            cn.langlang.javanter.runtime.environment.Environment env) {
        if (name == null) {
            return null;
        }
        if (env != null) {
            Class<?> imported = env.importedType(name);
            if (imported != null) return imported;
        }
        if (name.contains(".")) {
            return loadClassOrNull(name);
        }
        return resolveCommonClass(name);
    }

}
