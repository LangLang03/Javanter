package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.base.AbstractASTVisitor;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.interpreter.ImportedMethod;
import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.ClassLoading;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import java.util.*;
import static cn.langlang.javanter.analyzer.Diagnostic.Code.*;

/** The batch shares declarations only. Imports, local names and diagnostics belong to one source. */
public abstract class AnalyzerState extends AbstractASTVisitor<Void> {
    final List<Diagnostic> errors = new ArrayList<>();
    final List<Diagnostic> warnings = new ArrayList<>();
    final String currentFileName;
    final SourceTypes names;
    final Map<String, TypeInfo> classes;
    final Map<TypeDeclaration, TypeInfo> declarations = new LinkedHashMap<>();
    final Map<String, Type> definedVariables = new HashMap<>();
    final Set<String> typeParameters = new HashSet<>();
    final Map<String, TypeInfo> localTypes = new HashMap<>();
    private final Set<String> ambiguousTypes = new HashSet<>();
    private final Set<String> staticImports = new HashSet<>();
    private final Map<String, String> explicitImports = new HashMap<>();
    private final Map<FieldAccessExpression, Class<?>> hostFields = new IdentityHashMap<>();
    private final Map<String, Class<?>> hostClasses = new HashMap<>();
    private final Map<ScriptClass, TypeInfo> loaded = new IdentityHashMap<>();
    private final Interpreter engine;
    private final Environment globals;
    TypeInfo currentClass;
    String currentMethod;
    boolean inStaticContext;
    boolean catchesLookupFailure;

    AnalyzerState(String file, CompilationUnit unit, Map<String, TypeInfo> classes, Interpreter engine) {
        currentFileName = file;
        names = new SourceTypes(unit);
        this.classes = classes;
        this.engine = engine;
        globals = engine.getGlobalEnv();
        for (var type : unit.getTypeDeclarations()) register(type, names.qualify(type.getName()), null);
    }

    private void register(TypeDeclaration type, String name, TypeInfo enclosing) {
        var info = new TypeInfo(name, type, enclosing);
        declarations.put(type, info);
        if (classes.putIfAbsent(name, info) != null) addError(type, DUPLICATE_TYPE, "Duplicate type: " + name);
        for (var nested : SourceTypes.nested(type)) register(nested, name + "." + nested.getName(), info);
    }

    // Resolve each parent in the declaring file, before checking any method bodies.
    void linkParents(TypeInfo info) {
        TypeInfo previous = currentClass;
        currentClass = info;
        for (Type parent : SourceTypes.parents(info.declaration)) {
            checkType(parent);
            var base = scriptType(parent.getName());
            if (base == null) {
                // A host parent; checkType already reported unresolved names.
            } else if (reaches(base, info, new HashSet<>())) {
                addError(parent, CYCLIC_INHERITANCE, "Cyclic inheritance: " + info.name);
            } else {
                info.parents.add(base);
            }
        }
        currentClass = previous;
    }

    private static boolean reaches(TypeInfo start, TypeInfo target, Set<TypeInfo> seen) {
        if (start == target) return true;
        if (!seen.add(start)) return false;
        for (var base : start.parents) if (reaches(base, target, seen)) return true;
        return false;
    }

    void addError(ASTNode node, Diagnostic.Code code, String message) {
        errors.add(diagnostic(node, Diagnostic.Severity.ERROR, code, message));
    }

    void warn(ASTNode node, Diagnostic.Code code, String message) {
        warnings.add(diagnostic(node, Diagnostic.Severity.WARNING, code, message));
    }

    private Diagnostic diagnostic(ASTNode node, Diagnostic.Severity level, Diagnostic.Code code, String message) {
        return new Diagnostic(level, node.getLine(), node.getColumn(), currentFileName,
                currentClass == null ? null : currentClass.name, currentMethod, message, code);
    }

    @Override
    public Void visitImportDeclaration(ImportDeclaration node) {
        String name = node.getName();
        int dot = name.lastIndexOf('.');
        String simple = name.substring(dot + 1);
        if (node.isStatic()) {
            String owner = node.ownerName();
            TypeInfo script = classes.get(owner);
            if (script == null) script = loadedType(globals.getClass(owner));
            if (script != null) {
                var members = new HashSet<String>();
                script.staticMembers(members, new HashSet<>());
                if (node.isAsterisk()) staticImports.addAll(members);
                else if (members.contains(simple)) staticImports.add(simple);
                else addError(node, UNKNOWN_IMPORT, "Cannot resolve static import '" + name + "'");
                return null;
            }
            Class<?> type = ClassLoading.loadClassOrNull(owner);
            if (type != null) {
                boolean found = false;
                for (var method : type.getMethods()) {
                    if (java.lang.reflect.Modifier.isStatic(method.getModifiers())
                            && (node.isAsterisk() || simple.equals(method.getName()))) {
                        staticImports.add(method.getName());
                        found = true;
                    }
                }
                for (var field : type.getFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers())
                            && (node.isAsterisk() || simple.equals(field.getName()))) {
                        staticImports.add(field.getName());
                        found = true;
                    }
                }
                if (found || node.isAsterisk()) return null;
            }
            addError(node, UNKNOWN_IMPORT, "Cannot resolve static import '" + name + "'");
        } else if (!node.isAsterisk() && !engine.supportsAnnotation(name)) {
            String previous = explicitImports.putIfAbsent(simple, name);
            if (previous != null && !previous.equals(name)) {
                addError(node, CONFLICTING_IMPORT, "Import conflict between " + previous + " and " + name);
            } else if (!knownScript(name) && ClassLoading.loadClassOrNull(name) == null) {
                addError(node, UNKNOWN_IMPORT, "Cannot resolve import '" + name + "'");
            }
        }
        return null;
    }

    private boolean knownScript(String name) { return classes.containsKey(name) || globals.hasClass(name); }

    private TypeInfo loadedType(ScriptClass type) {
        if (type == null) return null;
        var info = loaded.get(type);
        if (info != null) return info;
        info = new TypeInfo(type);
        loaded.put(type, info);
        if (type.getSuperClass() != null) info.parents.add(loadedType(type.getSuperClass()));
        for (var iface : type.getInterfaces()) if (iface != null) info.parents.add(loadedType(iface));
        return info;
    }

    TypeInfo scriptType(String name) {
        if (localTypes.containsKey(name)) return localTypes.get(name);
        for (var owner = currentClass; owner != null; owner = owner.enclosing) {
            String nestedName = owner.name + "." + name;
            var nested = localTypes.getOrDefault(nestedName, classes.get(nestedName));
            if (nested != null) return nested;
        }
        String key = names.resolve(name, this::knownScript);
        var info = classes.get(key);
        if (info != null) return info;
        var type = globals.getClass(key);
        int dot = key.indexOf('.');
        if (type == null && dot > 0) {
            var outer = globals.getClass(key.substring(0, dot));
            if (outer != null) type = globals.getClass(outer.getQualifiedName() + key.substring(dot));
        }
        return loadedType(type);
    }

    Class<?> hostType(String name) {
        if (hostClasses.containsKey(name)) return hostClasses.get(name);
        var result = findHostType(name);
        hostClasses.put(name, result);
        return result;
    }

    private Class<?> findHostType(String name) {
        String imported = names.imported(name);
        if (imported != null) return ClassLoading.loadClassOrNull(imported);
        var binding = globals.resolve(name);
        if (binding != null && binding.storedValue() instanceof Class<?> cls) return cls;
        Class<?> wildcard = null;
        for (var pkg : names.packages()) {
            var type = ClassLoading.loadClassOrNull(pkg + "." + name);
            if (type == null) continue;
            if (wildcard != null && wildcard != type) ambiguousTypes.add(name);
            wildcard = type;
        }
        if (wildcard != null) return wildcard;
        var type = ClassLoading.loadClassOrNull(name);
        return type != null || name.contains(".") ? type : ClassLoading.resolveCommonClass(name);
    }

    static boolean primitive(String name) {
        return switch (name) {
            case "int", "long", "short", "byte", "char", "boolean", "float", "double", "void" -> true;
            default -> false;
        };
    }

    boolean knownType(String name, ASTNode site) {
        if (primitive(name) || typeParameters.contains(name) || scriptType(name) != null) return true;
        var host = hostType(name);
        if (ambiguousTypes.contains(name)) addError(site, CONFLICTING_IMPORT, "Ambiguous type '" + name + "'");
        return host != null;
    }

    void checkType(Type type) {
        if (type == null || "var".equals(type.getName())) return;
        if (!knownType(type.getName(), type)) addError(type, UNKNOWN_TYPE, "Cannot resolve type '" + type.getName() + "'");
        for (var argument : type.getTypeArguments()) {
            checkType(argument.getType());
            checkType(argument.getBoundType());
        }
    }

    Boolean field(String name) {
        for (var owner = currentClass; owner != null; owner = owner.enclosing) {
            Boolean isStatic = owner.field(name);
            if (isStatic != null) return isStatic;
        }
        return null;
    }

    boolean variable(String name) {
        return definedVariables.containsKey(name) || staticImports.contains(name) || globals.hasVariable(name);
    }

    // Inspect signatures only. Reading a static field here could initialize a host class during lint.
    void checkHostField(FieldAccessExpression node, Class<?> owner) {
        String name = node.getFieldName();
        var member = hostField(owner, name);
        if (member == null) {
            if (!catchesLookupFailure) addError(node, UNKNOWN_FIELD,
                    "Cannot resolve field '" + name + "' in '" + owner.getName() + "'");
        } else if (!java.lang.reflect.Modifier.isStatic(member.getModifiers())) {
            addError(node, STATIC_CONTEXT, "Cannot access non-static field '" + name + "' from class '"
                    + owner.getName() + "'");
        } else {
            hostFields.put(node, member.getType());
        }
    }

    private static java.lang.reflect.Field hostField(Class<?> owner, String name) {
        try {
            return owner.getField(name);
        } catch (NoSuchFieldException missing) {
            for (var type = owner; type != null; type = type.getSuperclass()) {
                try {
                    return type.getDeclaredField(name);
                } catch (NoSuchFieldException ignored) {
                    // The runtime also supports declared fields on the class hierarchy.
                }
            }
            return null;
        }
    }

    void checkHostMethod(MethodInvocationExpression node, Class<?> owner) {
        boolean staticCall = owner != null;
        if (!staticCall) owner = hostFields.get(node.getTarget());
        if (owner == null || catchesLookupFailure) return;
        String name = node.getMethodName();
        int size = node.getArguments().size();
        boolean found = false;
        boolean instanceOnly = false;
        for (var method : owner.getMethods()) {
            if (!method.getName().equals(name)) continue;
            found = true;
            int count = method.getParameterCount();
            if (method.isVarArgs() ? size < count - 1 : size != count) continue;
            if (!staticCall || java.lang.reflect.Modifier.isStatic(method.getModifiers())) return;
            instanceOnly = true;
        }
        if (staticCall) {
            // A host Class handle also exposes reflection operations such as getName().
            for (var method : Class.class.getMethods()) if (method.getName().equals(name)) return;
        }
        if (instanceOnly) {
            addError(node, STATIC_CONTEXT, "Cannot call non-static method '" + name + "' from class '"
                    + owner.getName() + "'");
        } else if (found) {
            addError(node, ARGUMENT_COUNT, "No overload of '" + name + "' accepts " + size + " argument(s)");
        } else {
            addError(node, UNKNOWN_METHOD, "Cannot resolve method '" + name + "' in '" + owner.getName() + "'");
        }
    }

    void checkMethod(MethodInvocationExpression node, TypeInfo owner, boolean staticCall) {
        boolean qualified = node.getTarget() != null;
        String name = node.getMethodName();
        if (!qualified && (variable(name) || field(name) != null || ImportedMethod.implicit(name) != null)) return;
        var candidates = new ArrayList<TypeInfo.Signature>();
        for (var type = owner; type != null; type = qualified ? null : type.enclosing) {
            type.collectMethods(name, candidates, new HashSet<>());
            if (!candidates.isEmpty()) break;
        }
        if (candidates.isEmpty()) {
            if (owner != null && (isObjectMethod(name) || generatedMembers(owner))) return;
            if (staticCall) {
                for (var method : Class.class.getMethods()) if (method.getName().equals(name)) return;
            }
            addError(node, UNKNOWN_METHOD, "Cannot resolve method '" + name + "'"
                    + (qualified ? " in '" + owner.name + "'" : ""));
            return;
        }
        int count = node.getArguments().size();
        candidates.removeIf(method -> !method.accepts(count));
        if (candidates.isEmpty()) {
            if (!catchesLookupFailure) addError(node, ARGUMENT_COUNT,
                    "No overload of '" + name + "' accepts " + count + " argument(s)");
        } else if ((staticCall || !qualified && inStaticContext)
                && candidates.stream().noneMatch(TypeInfo.Signature::isStatic)) {
            addError(node, STATIC_CONTEXT, "Cannot call non-static method '" + name + "' from "
                    + (qualified ? "class '" + owner.name + "'" : "static context"));
        }
    }

    private boolean generatedMembers(TypeInfo type) {
        return type.declaration == null || type.declaration.getAnnotations().stream()
                .anyMatch(annotation -> engine.supportsAnnotation(annotation.getTypeName()));
    }

    private static boolean isObjectMethod(String name) {
        return switch (name) {
            case "toString", "hashCode", "equals", "getClass", "getDeclaringClass", "clone", "wait", "notify", "notifyAll" -> true;
            default -> false;
        };
    }
}
