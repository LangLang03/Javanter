package cn.langlang.javanter.language;

import cn.langlang.javanter.ast.declaration.MethodDeclaration;
import cn.langlang.javanter.runtime.model.*;
import java.util.*;

/** The compile-time overload is fixed. The implementation still depends on the actual receiver. */
public final class CallBinding {
    private final MethodDeclaration declaration;
    private final String owner;
    CallBinding(String owner,MethodDeclaration declaration) {
        this.owner = owner;
        this.declaration = declaration;
    }
    public ScriptMethod resolve(ScriptClass type) {
        for (var c=type;c!=null;c=c.getSuperClass()) {
            var methods = c.getMethods().get(declaration.getName());
            if (methods==null) continue;
            for (var m:methods) {
                if (m.isStatic() && !owner.equals(c.getQualifiedName())) continue;
                if (m.getParameters().equals(declaration.getParameters())) return m;
                if (m.isStatic() || m.getParameters().size()!=declaration.getParameters().size()) continue;
                boolean same = true;
                for (int i=0;i<m.getParameters().size();i++) {
                    var a = m.getParameters().get(i).getType();
                    var b = declaration.getParameters().get(i).getType();
                    if (a==null || b==null || !a.getName().equals(b.getName()) || a.getArrayDimensions()!=b.getArrayDimensions()) {
                        same = false;
                        break;
                    }
                }
                if (same) return m;
            }
        }
        return null;
    }
}
