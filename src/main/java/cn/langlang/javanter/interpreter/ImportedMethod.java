package cn.langlang.javanter.interpreter;

/** Resolve overloads at the call site when the argument types are known. */
public record ImportedMethod(Class<?> owner, String name) {
    private static final java.util.Map<String, ImportedMethod> DEFAULTS = defaults();

    public static ImportedMethod implicit(String name) { return DEFAULTS.get(name); }

    private static java.util.Map<String, ImportedMethod> defaults() {
        var methods = new java.util.HashMap<String, ImportedMethod>();
        for (Class<?> owner : java.util.List.of(Math.class, System.class)) {
            for (var method : owner.getMethods()) {
                if (java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                    methods.put(method.getName(), new ImportedMethod(owner, method.getName()));
                }
            }
        }
        return java.util.Map.copyOf(methods);
    }
}
