package cn.langlang.javanter.api;

import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import java.util.List;
import java.util.Optional;

/** An entry point bound to a loaded source. Repeated runs share this program's static state. */
public final class Program {
    private final Interpreter engine;
    private final ScriptMethod main;

    Program(Interpreter engine, List<ScriptClass> types) {
        this.engine = engine;
        main = types.stream().flatMap(type -> type.getMethods("main").stream())
                .filter(Program::isMain).findFirst().orElse(null);
    }

    private static boolean isMain(ScriptMethod method) {
        return method.isStatic() && mainParameters(method.getParameters());
    }
    static boolean mainParameters(List<cn.langlang.javanter.ast.declaration.ParameterDeclaration> params) {
        if (params.size()!=1) return false;
        var parameter = params.get(0);
        var type = parameter.getType();
        return type != null && (type.getName().equals("String") || type.getName().equals("java.lang.String"))
                && (type.getArrayDimensions() == 1 || parameter.isVarArgs());
    }

    public Optional<String> entryPoint() {
        return Optional.ofNullable(main).map(method -> method.getDeclaringClass().getQualifiedName());
    }

    public Object run(String... arguments) {
        if (main == null) throw new IllegalStateException("No static main(String[]) entry point");
        engine.initializeClass(main.getDeclaringClass());
        return engine.invokeMethod(null, main, java.util.Collections.singletonList((Object) arguments.clone()));
    }
}
