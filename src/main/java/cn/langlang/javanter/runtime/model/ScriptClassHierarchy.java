package cn.langlang.javanter.runtime.model;

import java.util.HashSet;
import java.util.Set;

/**
 * Type-relation queries for {@link ScriptClass}: assignability and {@code isInstance}.
 *
 * <p>Extracted from {@code ScriptClass} so the model class stays focused on holding the
 * declaration data and its lookup facades. All hierarchy walking (interfaces, extended
 * interfaces, superclasses, cycles) lives here.</p>
 */
final class ScriptClassHierarchy {
    private ScriptClassHierarchy() {}

    /** {@code self} is the same type as, a supertype of, or a super-interface of other. */
    public static boolean isAssignableFrom(ScriptClass self, ScriptClass other) {
        if (self == other) {
            return true;
        }
        if (other == null) {
            return false;
        }
        return isAssignableFromHelper(self, other, new HashSet<>());
    }

    private static boolean isAssignableFromHelper(ScriptClass self, ScriptClass other,
                                                  Set<ScriptClass> visited) {
        if (self == other) {
            return true;
        }
        if (other == null || !visited.add(other)) {
            return false;
        }

        if (other.getSuperClass() != null
                && isAssignableFromHelper(self, other.getSuperClass(), visited)) {
            return true;
        }

        for (ScriptClass iface : other.getInterfaces()) {
            if (isAssignableFromHelper(self, iface, visited)) {
                return true;
            }
            if (iface.getSuperClass() != null
                    && isAssignableFromHelper(self, iface.getSuperClass(), visited)) {
                return true;
            }
            for (ScriptClass extendedIface : iface.getInterfaces()) {
                if (isAssignableFromHelper(self, extendedIface, visited)) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Whether {@code obj} is an instance of the type represented by {@code self}.
     * Handles script objects (via their script class) and host objects (by name).
     */
    public static boolean isInstance(ScriptClass self, Object obj) {
        if (obj == null) {
            return false;
        }

        if (obj instanceof RuntimeObject) {
            RuntimeObject runtimeObject = (RuntimeObject) obj;
            return isAssignableFrom(self, runtimeObject.getScriptClass());
        }

        String typeName = self.getName();
        if ("Object".equals(typeName) || "java.lang.Object".equals(typeName)
                || "java.lang.Object".equals(self.getQualifiedName())) {
            return true;
        }

        Class<?> objClass = obj.getClass();
        if (TypeMatcher.isHostTypeMatch(objClass, typeName)
                || TypeMatcher.isHostTypeMatch(objClass, self.getQualifiedName())) {
            return true;
        }

        // Resolve the (possibly host) type by name and delegate to the JVM.
        Class<?> targetClass = TypeMatcher.resolveHostClass(self.getQualifiedName());
        return targetClass != null && targetClass.isInstance(obj);
    }
}
