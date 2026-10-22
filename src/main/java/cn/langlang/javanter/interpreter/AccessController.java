package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.runtime.model.RuntimeObject;

public final class AccessController {
    private AccessController() {}

    public static void checkMethodAccess(ScriptMethod method, ScriptClass targetClass,
                                          Environment currentEnv) {
        int modifiers = method.getModifiers();
        ScriptClass currentClass = currentEnv.getCurrentClass();

        if (isPublic(modifiers)) {
            return;
        }

        if (isPrivate(modifiers)) {
            if (targetClass != null && (targetClass.equals(currentClass)
                    || sameTopLevelClass(targetClass, currentClass))) {
                return;
            }
            throw new RuntimeException("Cannot access private method '" + method.getName() +
                "' from class '" + (currentClass != null ? currentClass.getName() : "<unknown>") + "'");
        }

        if (isProtected(modifiers)) {
            if (targetClass != null && targetClass.equals(currentClass)) {
                return;
            }
            if (currentClass != null && isSubclassOf(currentClass, targetClass)) {
                return;
            }
            if (isSamePackage(currentClass, targetClass)) {
                return;
            }
            throw new RuntimeException("Cannot access protected method '" + method.getName() +
                "' from class '" + (currentClass != null ? currentClass.getName() : "<unknown>") + "'");
        }

        if (isPackagePrivate(modifiers)) {
            if (isSamePackage(currentClass, targetClass)) {
                return;
            }
            throw new RuntimeException("Cannot access package-private method '" + method.getName() +
                "' from class '" + (currentClass != null ? currentClass.getName() : "<unknown>") + "'");
        }
    }

    public static void checkFieldAccess(ScriptField field, ScriptClass targetClass,
                                         Environment currentEnv) {
        int modifiers = field.getModifiers();
        ScriptClass currentClass = currentEnv.getCurrentClass();

        if (isPublic(modifiers)) {
            return;
        }

        if (isPrivate(modifiers)) {
            if (targetClass != null && (targetClass.equals(currentClass)
                    || sameTopLevelClass(targetClass, currentClass))) {
                return;
            }
            throw new RuntimeException("Cannot access private field '" + field.getName() +
                "' from class '" + (currentClass != null ? currentClass.getName() : "<unknown>") + "'");
        }

        if (isProtected(modifiers)) {
            if (targetClass != null && targetClass.equals(currentClass)) {
                return;
            }
            if (currentClass != null && isSubclassOf(currentClass, targetClass)) {
                return;
            }
            if (isSamePackage(currentClass, targetClass)) {
                return;
            }
            throw new RuntimeException("Cannot access protected field '" + field.getName() +
                "' from class '" + (currentClass != null ? currentClass.getName() : "<unknown>") + "'");
        }

        if (isPackagePrivate(modifiers)) {
            if (isSamePackage(currentClass, targetClass)) {
                return;
            }
            throw new RuntimeException("Cannot access package-private field '" + field.getName() +
                "' from class '" + (currentClass != null ? currentClass.getName() : "<unknown>") + "'");
        }
    }

    public static void checkClassAccess(ScriptClass targetClass, Environment currentEnv) {
        int modifiers = targetClass.getModifiers();
        ScriptClass currentClass = currentEnv.getCurrentClass();

        if (isPublic(modifiers)) {
            return;
        }

        if (isPackagePrivate(modifiers)) {
            if (isSamePackage(currentClass, targetClass)) {
                return;
            }
            throw new RuntimeException("Cannot access package-private class '" + targetClass.getName() +
                "' from class '" + (currentClass != null ? currentClass.getName() : "<unknown>") + "'");
        }
    }

    public static void checkConstructorAccess(ScriptMethod constructor, ScriptClass targetClass,
                                               Environment currentEnv) {
        checkMethodAccess(constructor, targetClass, currentEnv);
    }

    private static boolean isPublic(int modifiers) {
        return (modifiers & Modifier.PUBLIC) != 0;
    }

    private static boolean isPrivate(int modifiers) {
        return (modifiers & Modifier.PRIVATE) != 0;
    }

    private static boolean isProtected(int modifiers) {
        return (modifiers & Modifier.PROTECTED) != 0;
    }

    private static boolean isPackagePrivate(int modifiers) {
        return !isPublic(modifiers) && !isPrivate(modifiers) && !isProtected(modifiers);
    }

    private static boolean isSubclassOf(ScriptClass subclass, ScriptClass superclass) {
        ScriptClass current = subclass;
        while (current != null) {
            if (current.equals(superclass)) {
                return true;
            }
            current = current.getSuperClass();
        }
        return false;
    }

    private static boolean isSamePackage(ScriptClass class1, ScriptClass class2) {
        if (class1 == null || class2 == null) {
            return false;
        }
        String package1 = packageOf(class1);
        String package2 = packageOf(class2);
        return package1 != null && package1.equals(package2);
    }

    /**
     * Package of the *top-level* class. Nested types belong to the package of their
     * outermost enclosing class, so deriving the package from the qualified name of a
     * nested type (e.g. {@code Outer.Inner}) would wrongly split one compilation unit
     * into two packages.
     */
    private static String packageOf(ScriptClass scriptClass) {
        ScriptClass topLevel = topLevelClass(scriptClass);
        String qualifiedName = topLevel.getQualifiedName();
        if (qualifiedName == null) {
            return null;
        }
        int lastDot = qualifiedName.lastIndexOf('.');
        return lastDot > 0 ? qualifiedName.substring(0, lastDot) : "";
    }

    private static ScriptClass topLevelClass(ScriptClass scriptClass) {
        ScriptClass current = scriptClass;
        while (current != null && current.getEnclosingClass() != null) {
            current = current.getEnclosingClass();
        }
        return current;
    }

    /** Java nestmates: an enclosing class and its nested types share private access. */
    private static boolean sameTopLevelClass(ScriptClass first, ScriptClass second) {
        if (first == null || second == null) {
            return false;
        }
        return topLevelClass(first).equals(topLevelClass(second));
    }

    public static boolean isAccessibleFrom(ScriptMethod method, ScriptClass targetClass,
                                            ScriptClass fromClass) {
        int modifiers = method.getModifiers();

        if (isPublic(modifiers)) return true;

        if (isPrivate(modifiers)) {
            return targetClass != null && targetClass.equals(fromClass);
        }

        if (isProtected(modifiers)) {
            if (targetClass != null && targetClass.equals(fromClass)) return true;
            if (isSubclassOf(fromClass, targetClass)) return true;
            return isSamePackage(fromClass, targetClass);
        }

        return isSamePackage(fromClass, targetClass);
    }

    public static boolean isAccessibleFrom(ScriptField field, ScriptClass targetClass,
                                            ScriptClass fromClass) {
        int modifiers = field.getModifiers();

        if (isPublic(modifiers)) return true;

        if (isPrivate(modifiers)) {
            return targetClass != null && targetClass.equals(fromClass);
        }

        if (isProtected(modifiers)) {
            if (targetClass != null && targetClass.equals(fromClass)) return true;
            if (isSubclassOf(fromClass, targetClass)) return true;
            return isSamePackage(fromClass, targetClass);
        }

        return isSamePackage(fromClass, targetClass);
    }
}
