package cn.langlang.javanter.analyzer;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.misc.Annotation;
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
            if (type instanceof ClassDeclaration) {
                registerClass((ClassDeclaration) type);
            } else if (type instanceof InterfaceDeclaration) {
                registerInterface((InterfaceDeclaration) type);
            } else if (type instanceof EnumDeclaration) {
                registerEnum((EnumDeclaration) type);
            } else if (type instanceof RecordDeclaration) {
                registerRecord((RecordDeclaration) type);
            }
        }
    }
    
    private void registerRecord(RecordDeclaration node) {
        ScriptClassInfo info = new ScriptClassInfo(node.getName(), node.getModifiers() | Modifier.FINAL | Modifier.RECORD);
        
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
    
    protected boolean isPredefinedClass(String name) {
        Set<String> predefined = new HashSet<>(Arrays.asList(
            "System", "Math", "String", "Integer", "Long", "Double", "Float",
            "Boolean", "Character", "Byte", "Short", "Object", "Class",
            "Exception", "RuntimeException", "Error", "Throwable",
            "List", "ArrayList", "Map", "HashMap", "Set", "HashSet",
            "Arrays", "Collections", "Objects", "Optional",
            "Runnable", "Thread", "StringBuilder", "StringBuffer",
            "File", "Path", "Paths", "Files", "IOException",
            "InputStream", "OutputStream", "Reader", "Writer",
            "Scanner", "PrintStream", "PrintWriter",
            "Date", "Calendar", "TimeZone",
            "Pattern", "Matcher", "Regex",
            "Function", "Consumer", "Supplier", "Predicate", "BiFunction",
            "Stream", "IntStream", "LongStream", "DoubleStream",
            "Collectors", "OptionalInt", "OptionalLong", "OptionalDouble",
            "UUID", "Random", "Timer", "TimerTask",
            "out", "err", "in", "PI", "E"
        ));
        return predefined.contains(name);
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
