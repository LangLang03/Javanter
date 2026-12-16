package cn.langlang.javanter;

import cn.langlang.javanter.api.*;
import cn.langlang.javanter.ast.base.ASTVisitor;
import cn.langlang.javanter.ast.declaration.InitializerBlock;
import cn.langlang.javanter.ast.declaration.TypeDeclaration;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.statement.Statement;
import cn.langlang.javanter.interpreter.evaluator.ExpressionEvaluator;
import cn.langlang.javanter.interpreter.executor.DeclarationExecutor;
import cn.langlang.javanter.interpreter.executor.StatementExecutor;
import cn.langlang.javanter.runtime.ExecutionContext;
import cn.langlang.javanter.runtime.environment.Environment;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Guard dependency direction, explicit AST handling and session ownership. */
class ArchitectureGuardTest {
    private static final Path ROOT = Path.of("src/main/java/cn/langlang/javanter");

    private static List<Path> sources() throws IOException {
        try (var files = Files.walk(ROOT)) {
            return files.filter(path -> path.toString().endsWith(".java")).map(ROOT::relativize).toList();
        }
    }

    @Test
    void internalLayersDoNotImportTheirCallers() throws IOException {
        var violations = new ArrayList<String>();
        for (var file : sources()) {
            if (file.getNameCount() == 1) continue; // CLI adapter
            String layer = file.getName(0).toString();
            Set<String> forbidden = new HashSet<>();
            if (!layer.equals("api")) forbidden.add("api");
            if (Set.of("lexer", "parser", "ast").contains(layer)) forbidden.addAll(List.of("runtime", "interpreter"));
            if (layer.equals("runtime")) forbidden.addAll(List.of("parser", "interpreter"));
            if (file.startsWith(Path.of("interpreter", "evaluator"))) forbidden.add("interpreter.executor");
            var text = Files.readString(ROOT.resolve(file));
            for (var dependency : forbidden) {
                if (text.contains("cn.langlang.javanter." + dependency + ".")) violations.add(file + " -> " + dependency);
            }
        }
        assertTrue(violations.isEmpty(), violations.toString());
    }

    @Test
    void jdkCompilerApisStayInTheOptionalAdapter() throws IOException {
        // Android has no jdk.compiler module, so only the optional jdk package may
        // touch javac. The core must build and run without those dependencies.
        var violations = new ArrayList<String>();
        for (var file : sources()) {
            if (file.getNameCount() == 1) continue; // CLI adapter
            if (file.getName(0).toString().equals("jdk")) continue;
            var text = Files.readString(ROOT.resolve(file));
            for (var dependency : List.of("com.sun.", "javax.tools.", "javax.lang.model.",
                    "cn.langlang.javanter.jdk.")) {
                if (text.contains(dependency)) violations.add(file + " -> " + dependency);
            }
        }
        assertTrue(violations.isEmpty(), violations.toString());
    }

    @Test
    void everyExecutableNodeHasAnExplicitVisitor() throws ReflectiveOperationException {
        for (var visit : ASTVisitor.class.getDeclaredMethods()) {
            Class<?> node = visit.getParameterTypes()[0];
            Class<?> executor;
            if (Expression.class.isAssignableFrom(node)) executor = ExpressionEvaluator.class;
            else if (Statement.class.isAssignableFrom(node) || node == InitializerBlock.class) executor = StatementExecutor.class;
            else if (TypeDeclaration.class.isAssignableFrom(node)) executor = DeclarationExecutor.class;
            else continue;
            assertEquals(executor, executor.getMethod(visit.getName(), node).getDeclaringClass(),
                    () -> node.getSimpleName() + " must not inherit a no-op visitor");
        }
    }

    @Test
    void noStaticExecutionContextOrThreadLocal() throws IOException, ClassNotFoundException {
        for (var file : sources()) {
            String name = file.toString().replace('\\', '.').replace('/', '.').replaceFirst("\\.java$", "");
            var type = Class.forName("cn.langlang.javanter." + name, false, getClass().getClassLoader());
            checkState(type);
        }
    }

    private static void checkState(Class<?> type) {
        for (var field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) continue;
            assertFalse(ThreadLocal.class.isAssignableFrom(field.getType()) || isEngineState(field.getType()), field::toString);
        }
        for (var nested : type.getDeclaredClasses()) checkState(nested);
    }

    @Test
    void sessionApiDoesNotExposeExecutionStateOrParserNodes() {
        for (var api : List.of(JavaSession.class, Prepared.class, Program.class, Source.class, Input.class, Execution.class)) {
            for (var method : api.getDeclaredMethods()) {
                if (!Modifier.isPublic(method.getModifiers())) continue;
                assertFalse(isEngineState(method.getReturnType()), method::toString);
                for (var parameter : method.getParameterTypes()) assertFalse(isEngineState(parameter), method::toString);
                assertFalse(method.toGenericString().contains("cn.langlang.javanter.ast."), method::toString);
            }
        }
    }

    private static boolean isEngineState(Class<?> type) {
        return ExecutionContext.class.isAssignableFrom(type) || Environment.class.isAssignableFrom(type);
    }
}
