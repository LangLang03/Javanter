package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.MethodInvocationExpression;
import cn.langlang.javanter.ast.misc.CompilationUnit;
import cn.langlang.javanter.ast.misc.EnumConstant;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.misc.Modifier;
import java.util.*;

/**
 * Shared state and symbol-collection phase of static analysis.
 *
 * <p>Extracted from {@code StaticAnalyzer}: the analyzer had grown into a God Class
 * combining the analysis state/symbol table, the declaration pass, diagnostics and the
 * AST visitor itself. The visitor (in {@code StaticAnalyzer}) now inherits this state,
 * so it stays focused on analysis rules.</p>
 */
public abstract class AnalyzerState extends cn.langlang.javanter.ast.base.AbstractASTVisitor<Void> {
    final List<LintError> errors;
    final List<LintWarning> warnings;
    String currentFileName;
    ScriptClassInfo currentClass;
    MethodInfo currentMethod;
    boolean inStaticContext;
    final Set<String> definedVariables;
    final Map<String, ScriptClassInfo> classes;
    final Set<String> importedClasses;
    final Set<String> staticImportedNames = new HashSet<>();
    boolean staticWildcardImport;

    protected AnalyzerState() {
        this.errors = new ArrayList<>();
        this.warnings = new ArrayList<>();
        this.definedVariables = new HashSet<>();
        this.classes = new HashMap<>();
        this.importedClasses = new HashSet<>();
        this.inStaticContext = false;
    }

    public List<LintError> getErrors() {
        return errors;
    }

    public List<LintWarning> getWarnings() {
        return warnings;
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }

    public void setFileName(String fileName) {
        this.currentFileName = fileName;
    }

    protected void firstPass(CompilationUnit unit) {
        for (TypeDeclaration type : unit.getTypeDeclarations()) {
            registerType(type);
        }
    }

    /**
     * Registers a type and, recursively, its nested types. Nested enums/records/
     * interfaces used to be invisible to the analyzer, so a legal {@code Color.RED}
     * inside the enclosing class was reported as an unresolved symbol by the CLI.
     */
    private void registerType(TypeDeclaration type) {
        if (type instanceof ClassDeclaration) {
            ClassDeclaration declaration = (ClassDeclaration) type;
            registerClass(declaration);
            for (TypeDeclaration nested : declaration.getNestedTypes()) {
                registerType(nested);
            }
        } else if (type instanceof InterfaceDeclaration) {
            InterfaceDeclaration declaration = (InterfaceDeclaration) type;
            registerInterface(declaration);
            for (TypeDeclaration nested : declaration.getNestedTypes()) {
                registerType(nested);
            }
        } else if (type instanceof EnumDeclaration) {
            EnumDeclaration declaration = (EnumDeclaration) type;
            registerEnum(declaration);
            for (TypeDeclaration nested : declaration.getNestedTypes()) {
                registerType(nested);
            }
        } else if (type instanceof RecordDeclaration) {
            RecordDeclaration declaration = (RecordDeclaration) type;
            registerRecord(declaration);
            for (TypeDeclaration nested : declaration.getNestedTypes()) {
                registerType(nested);
            }
        }
    }

    private void registerRecord(RecordDeclaration node) {
        ScriptClassInfo info = new ScriptClassInfo(node.getName(), node.getModifiers() | Modifier.FINAL | Modifier.RECORD);
        for (Type iface : node.getImplementsInterfaces()) {
            info.addSuperType(iface.getName());
        }

        for (RecordDeclaration.RecordComponent component : node.getComponents()) {
            info.addField(component.getName(), Modifier.PUBLIC | Modifier.FINAL);
            definedVariables.add(component.getName());
        }

        for (MethodDeclaration method : node.getMethods()) {
            info.addMethod(method.getName(), method.getModifiers(), method.getParameters());
        }

        classes.put(node.getName(), info);
    }

    private void registerEnum(EnumDeclaration node) {
        ScriptClassInfo info = new ScriptClassInfo(node.getName(), node.getModifiers() | Modifier.ENUM);
        info.setStatic(false);

        for (EnumConstant constant : node.getConstants()) {
            importedClasses.add(constant.getName());
        }

        for (FieldDeclaration field : node.getFields()) {
            info.addField(field.getName(), field.getModifiers());
        }

        for (MethodDeclaration method : node.getMethods()) {
            info.addMethod(method.getName(), method.getModifiers(), method.getParameters());
        }

        classes.put(node.getName(), info);
    }

    private void registerClass(ClassDeclaration node) {
        ScriptClassInfo info = new ScriptClassInfo(node.getName(), node.getModifiers());
        info.setStatic((node.getModifiers() & Modifier.STATIC) != 0);
        if (node.getSuperClass() != null) {
            info.addSuperType(node.getSuperClass().getName());
        }
        for (Type iface : node.getInterfaces()) {
            info.addSuperType(iface.getName());
        }

        if ((node.getModifiers() & Modifier.SEALED) != 0) {
            if (node.getPermittedSubtypes() != null && !node.getPermittedSubtypes().isEmpty()) {
                for (Type permitted : node.getPermittedSubtypes()) {
                    info.addPermittedSubclass(permitted.getName());
                }
            } else {
                warnings.add(new LintWarning(
                    node.getLine(),
                    node.getColumn(),
                    currentFileName,
                    node.getName(),
                    null,
                    "Sealed class should have a permits clause"
                ));
            }
        }

        if ((node.getModifiers() & Modifier.NON_SEALED) != 0) {
            if ((node.getModifiers() & Modifier.FINAL) != 0) {
                warnings.add(new LintWarning(
                    node.getLine(),
                    node.getColumn(),
                    currentFileName,
                    node.getName(),
                    null,
                    "Class cannot be both non-sealed and final"
                ));
            }
        }

        for (FieldDeclaration field : node.getFields()) {
            info.addField(field.getName(), field.getModifiers());
        }

        for (MethodDeclaration method : node.getMethods()) {
            info.addMethod(method.getName(), method.getModifiers(), method.getParameters());
        }

        classes.put(node.getName(), info);
    }

    private void registerInterface(InterfaceDeclaration node) {
        ScriptClassInfo info = new ScriptClassInfo(node.getName(), node.getModifiers() | Modifier.INTERFACE);
        for (Type extended : node.getExtendsInterfaces()) {
            info.addSuperType(extended.getName());
        }

        for (MethodDeclaration method : node.getMethods()) {
            int modifiers = method.getModifiers();
            if ((modifiers & Modifier.PRIVATE) != 0) {
                if ((modifiers & Modifier.STATIC) == 0 && method.getBody() == null) {
                    warnings.add(new LintWarning(
                        method.getLine(),
                        method.getColumn(),
                        currentFileName,
                        node.getName(),
                        method.getName(),
                        "Private interface method should have a body"
                    ));
                }
            }
            info.addMethod(method.getName(), modifiers, method.getParameters());
        }

        classes.put(node.getName(), info);
    }

    protected void addError(ASTNode node, String message) {
        errors.add(new LintError(
            node.getLine(),
            node.getColumn(),
            currentFileName,
            currentClass != null ? currentClass.getName() : null,
            currentMethod != null ? currentMethod.getName() : null,
            message
        ));
    }

    protected void addWarning(ASTNode node, String message) {
        warnings.add(new LintWarning(
            node.getLine(),
            node.getColumn(),
            currentFileName,
            currentClass != null ? currentClass.getName() : null,
            currentMethod != null ? currentMethod.getName() : null,
            message
        ));
    }

    protected boolean isDefined(String name) {
        if (definedVariables.contains(name)) {
            return true;
        }
        if (importedClasses.contains(name)) {
            return true;
        }
        if (classes.containsKey(name)) {
            return true;
        }
        if (currentClass != null && currentClass.hasField(name)) {
            return true;
        }
        if (isPredefinedClass(name)) {
            return true;
        }
        return false;
    }

    /**
     * A symbol is predefined when it is one of the implicitly available values
     * ({@code out}/{@code err}/{@code in}/{@code PI}/{@code E}) or a host class the
     * interpreter can resolve (single implementation shared with runtime lookups; the
     * old hard-coded whitelist drifted from it).
     */
    protected boolean isPredefinedClass(String name) {
        switch (name) {
            case "out":
            case "err":
            case "in":
            case "PI":
            case "E":
                return true;
            default:
                break;
        }
        return isHostType(name);
    }

    /** True when the name resolves to a host class through the shared resolver. */
    protected boolean isHostType(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        return cn.langlang.javanter.runtime.ClassLoading.loadClassOrNull(name) != null
                || cn.langlang.javanter.runtime.ClassLoading.resolveCommonClass(name) != null;
    }

    /**
     * Whether a type position name can be resolved: primitive, script type (including
     * nested types), imported class or a host class.
     */
    /** D19: unqualified calls must resolve to a class method or a static import. */
    protected void checkUnqualifiedMethodCall(MethodInvocationExpression node) {
        String name = node.getMethodName();
        if (currentClass == null || "this".equals(name) || "super".equals(name)) {
            return;
        }
        if (staticWildcardImport || staticImportedNames.contains(name)) {
            return;
        }
        if (findMethodInHierarchy(currentClass.getName(), name, new HashSet<>()) != null) {
            return;
        }
        addError(node, "Cannot resolve method '" + name + "'");
    }

    protected void checkTypeResolvable(Type type, cn.langlang.javanter.ast.base.ASTNode node) {
        if (type == null || type.getArrayDimensions() > 0) {
            return;
        }
        if (!isPrimitiveTypeName(type.getName()) && !isTypeResolvable(type.getName())) {
            addError(node, "Cannot resolve type '" + type.getName() + "'");
        }
    }

    /** Finds a method on the class, its superclasses and its interfaces. */
    protected MethodInfo findMethodInHierarchy(String className, String methodName,
                                               Set<String> visited) {
        if (className == null || !visited.add(className)) {
            return null;
        }
        ScriptClassInfo info = classes.get(className);
        if (info == null) {
            return null;
        }
        MethodInfo method = info.getMethod(methodName);
        if (method != null) {
            return method;
        }
        for (String superType : info.getSuperTypes()) {
            MethodInfo inherited = findMethodInHierarchy(superType, methodName, visited);
            if (inherited != null) {
                return inherited;
            }
        }
        return null;
    }

    protected boolean isTypeResolvable(String typeName) {
        if (typeName == null || typeName.isEmpty()) {
            return false;
        }
        if (isPrimitiveTypeName(typeName)) {
            return true;
        }
        if (classes.containsKey(typeName) || importedClasses.contains(typeName)) {
            return true;
        }
        if (isHostType(typeName)) {
            return true;
        }
        int lastDot = typeName.lastIndexOf('.');
        if (lastDot > 0) {
            String last = typeName.substring(lastDot + 1);
            if (classes.containsKey(last) || importedClasses.contains(last)) {
                return true;
            }
        }
        return false;
    }

    protected static boolean isPrimitiveTypeName(String name) {
        switch (name) {
            case "int": case "long": case "short": case "byte":
            case "char": case "boolean": case "float": case "double":
            case "void":
                return true;
            default:
                return false;
        }
    }

    public static class LintError {
        private final int line;
        private final int column;
        private final String fileName;
        private final String className;
        private final String methodName;
        private final String message;

        public LintError(int line, int column, String fileName, String className, String methodName, String message) {
            this.line = line;
            this.column = column;
            this.fileName = fileName;
            this.className = className;
            this.methodName = methodName;
            this.message = message;
        }

        public int getLine() { return line; }
        public int getColumn() { return column; }
        public String getFileName() { return fileName; }
        public String getClassName() { return className; }
        public String getMethodName() { return methodName; }
        public String getMessage() { return message; }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            if (fileName != null) {
                sb.append(fileName).append(":");
            }
            sb.append(line).append(":").append(column).append(": error: ");
            sb.append(message);
            if (className != null) {
                sb.append(" (in ").append(className);
                if (methodName != null) {
                    sb.append(".").append(methodName);
                }
                sb.append(")");
            }
            return sb.toString();
        }
    }

    /**
     * Represents a static analysis warning that doesn't prevent execution.
     *
     * <p>Warnings indicate potential issues or non-optimal code patterns
     * that should be reviewed by the developer.</p>
     */
    public static class LintWarning {
        private final int line;
        private final int column;
        private final String fileName;
        private final String className;
        private final String methodName;
        private final String message;

        public LintWarning(int line, int column, String fileName, String className, String methodName, String message) {
            this.line = line;
            this.column = column;
            this.fileName = fileName;
            this.className = className;
            this.methodName = methodName;
            this.message = message;
        }

        public int getLine() { return line; }
        public int getColumn() { return column; }
        public String getFileName() { return fileName; }
        public String getClassName() { return className; }
        public String getMethodName() { return methodName; }
        public String getMessage() { return message; }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            if (fileName != null) {
                sb.append(fileName).append(":");
            }
            sb.append(line).append(":").append(column).append(": warning: ");
            sb.append(message);
            return sb.toString();
        }
    }

    /**
     * Container for the results of static analysis.
     *
     * <p>Contains all errors and warnings found during analysis and provides
     * utility methods to check analysis status and print formatted reports.</p>
     *
     * @see LintError
     * @see LintWarning
     */

    static class ScriptClassInfo {
        private final String name;
        private final int modifiers;
        private final Map<String, FieldInfo> fields;
        private final Map<String, List<MethodInfo>> methods;
        private final Set<String> permittedSubclasses;
        private final List<String> superTypes = new ArrayList<>();
        private boolean isStatic;

        public ScriptClassInfo(String name, int modifiers) {
            this.name = name;
            this.modifiers = modifiers;
            this.fields = new HashMap<>();
            this.methods = new HashMap<>();
            this.permittedSubclasses = new HashSet<>();
        }

        public String getName() { return name; }
        public int getModifiers() { return modifiers; }
        public boolean isStatic() { return isStatic; }
        public void setStatic(boolean isStatic) { this.isStatic = isStatic; }
        public boolean isSealed() { return (modifiers & Modifier.SEALED) != 0; }
        public boolean isFinal() { return (modifiers & Modifier.FINAL) != 0; }

        public void addPermittedSubclass(String name) {
            permittedSubclasses.add(name);
        }

        public boolean isPermittedSubclass(String name) {
            return permittedSubclasses.contains(name);
        }

        public void addField(String name, int modifiers) {
            fields.put(name, new FieldInfo(name, modifiers));
        }

        public FieldInfo getField(String name) {
            return fields.get(name);
        }

        public boolean hasField(String name) {
            return fields.containsKey(name);
        }

        public void addMethod(String name, int modifiers, List<ParameterDeclaration> params) {
            methods.computeIfAbsent(name, k -> new ArrayList<>())
                .add(new MethodInfo(name, modifiers, params != null ? params.size() : 0));
        }

        public MethodInfo getMethod(String name) {
            List<MethodInfo> methodList = methods.get(name);
            return methodList != null && !methodList.isEmpty() ? methodList.get(0) : null;
        }

        public void addSuperType(String typeName) {
            if (typeName != null) {
                superTypes.add(typeName);
            }
        }

        public List<String> getSuperTypes() {
            return superTypes;
        }
    }

    static class FieldInfo {
        private final String name;
        private final int modifiers;

        public FieldInfo(String name, int modifiers) {
            this.name = name;
            this.modifiers = modifiers;
        }

        public String getName() { return name; }
        public int getModifiers() { return modifiers; }
        public boolean isStatic() { return (modifiers & Modifier.STATIC) != 0; }
    }

    static class MethodInfo {
        private final String name;
        private final int modifiers;
        private final int paramCount;

        public MethodInfo(String name, int modifiers, int paramCount) {
            this.name = name;
            this.modifiers = modifiers;
            this.paramCount = paramCount;
        }

        public String getName() { return name; }
        public int getModifiers() { return modifiers; }
        public int getParamCount() { return paramCount; }
        public boolean isStatic() { return (modifiers & Modifier.STATIC) != 0; }
    }
}
