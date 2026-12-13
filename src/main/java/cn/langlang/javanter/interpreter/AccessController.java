package cn.langlang.javanter.interpreter;

import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import cn.langlang.javanter.runtime.model.ScriptMethod;

/** Member visibility is relative to the declaring type, even through a subclass receiver. */
public final class AccessController {
    private AccessController() {}

    public static void checkMethodAccess(ScriptMethod method, ScriptClass receiver, Environment env) {
        check(method.getModifiers(), "method", method.getName(),
                method.getDeclaringClass() == null ? receiver : method.getDeclaringClass(), env.getCurrentClass());
    }

    public static void checkFieldAccess(ScriptField field, ScriptClass receiver, Environment env) {
        check(field.getModifiers(), "field", field.getName(),
                field.getDeclaringClass() == null ? receiver : field.getDeclaringClass(), env.getCurrentClass());
    }

    private static void check(int modifiers, String kind, String name, ScriptClass owner, ScriptClass caller) {
        if ((modifiers & Modifier.PUBLIC) != 0 || owner != null && owner == caller) return;
        String visibility;
        if ((modifiers & Modifier.PRIVATE) != 0) {
            if (owner != null && outermost(owner) == outermost(caller)) return;
            visibility = "private";
        } else {
            if (owner != null && packageOf(owner).equals(packageOf(caller))) return;
            if ((modifiers & Modifier.PROTECTED) != 0) {
                for (var type = caller; type != null; type = type.getSuperClass()) {
                    if (type == owner) return;
                }
                visibility = "protected";
            } else {
                visibility = "package-private";
            }
        }
        throw new IllegalArgumentException("Cannot access " + visibility + " " + kind + " '" + name
                + "' from class '" + (caller == null ? "<unknown>" : caller.getName()) + "'");
    }

    private static ScriptClass outermost(ScriptClass type) {
        while (type != null && type.getEnclosingClass() != null) type = type.getEnclosingClass();
        return type;
    }

    private static String packageOf(ScriptClass type) {
        if (type == null) return ""; // A standalone snippet uses the unnamed package.
        String name = outermost(type).getQualifiedName();
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(0, dot);
    }
}
