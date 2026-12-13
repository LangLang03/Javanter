package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.ClassLoading;
import cn.langlang.javanter.runtime.ExecutionContext;
import cn.langlang.javanter.runtime.TypeConstants;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Imports are lexical. Only cache common types after checking the active source's bindings. */
public final class TypeRegistry {
    private record Resolved(ClassLoader loader, Class<?> type) {}

    private final ExecutionContext context;
    private final ConcurrentMap<String, Resolved> common = new ConcurrentHashMap<>();

    public TypeRegistry(ExecutionContext context) {
        this.context = context;
    }

    public Class<?> getClassLiteral(String name) {
        if (name == null) return null;
        Class<?> primitive = TypeConstants.getPrimitiveClass(name);
        if (primitive != null) return primitive;
        var imported = context.getCurrentEnv().importedType(name);
        if (imported != null) return imported;
        ClassLoader loader = ClassLoading.classLoader();
        Resolved cached = common.get(name);
        if (cached != null && cached.loader() == loader) return cached.type();
        Class<?> resolved = ClassLoading.resolveHostClass(name, null);
        if (resolved != null) common.put(name, new Resolved(loader, resolved));
        return resolved;
    }
}
