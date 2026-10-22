package cn.langlang.javanter.annotation;

import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.misc.Modifier;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.runtime.model.RuntimeObject;
import java.util.*;

public class DataAnnotationProcessor extends AbstractAnnotationProcessor {
    
    private static final Set<String> LOMBOK_ANNOTATIONS = new HashSet<>(Arrays.asList(
        "Data", "Getter", "Setter", "ToString",
        "EqualsAndHashCode", "NoArgsConstructor", "AllArgsConstructor"
    ));
    
    private static final Set<Integer> TYPE_ELEMENT = new HashSet<>(Collections.singleton(
        ProcessingContext.TYPE
    ));
    
    public DataAnnotationProcessor() {
        super("DataAnnotationProcessor", "lombok", LOMBOK_ANNOTATIONS, TYPE_ELEMENT);
    }
    
    @Override
    public void process(ProcessingContext context) {
        ClassDeclaration classDecl = context.asClassDeclaration();
        if (classDecl == null) {
            return;
        }
        
        ScriptClass scriptClass = context.getScriptClass();
        String annotationName = context.getAnnotationName();
        
        if (annotationName == null) {
            return;
        }
        
        String simpleName = annotationName;
        int lastDot = annotationName.lastIndexOf('.');
        if (lastDot >= 0) {
            simpleName = annotationName.substring(lastDot + 1);
        }
        
        boolean isData = simpleName.equals("Data");
        boolean isGetter = simpleName.equals("Getter");
        boolean isSetter = simpleName.equals("Setter");
        boolean isToString = simpleName.equals("ToString");
        boolean isEqualsAndHashCode = simpleName.equals("EqualsAndHashCode");
        boolean isNoArgsConstructor = simpleName.equals("NoArgsConstructor");
        boolean isAllArgsConstructor = simpleName.equals("AllArgsConstructor");
        
        if (isData) {
            isGetter = true;
            isSetter = true;
            isToString = true;
            isEqualsAndHashCode = true;
        }
        
        String className = classDecl.getName();
        // Snapshot the instance fields ONCE: the same ordering must be used for the
        // generated parameters and for the values assigned by the constructor body.
        List<FieldDeclaration> instanceFields = instanceFieldsOf(classDecl);
        
        for (FieldDeclaration field : instanceFields) {
            String fieldName = field.getName();
            Type fieldType = field.getType();
            
            if (isGetter) {
                addMethodIfAbsent(scriptClass, createGetterMethod(fieldName, fieldType, scriptClass));
            }
            
            if (isSetter) {
                addMethodIfAbsent(scriptClass, createSetterMethod(fieldName, fieldType, scriptClass));
            }
        }
        
        if (isToString) {
            addMethodIfAbsent(scriptClass, createToStringMethod(classDecl, scriptClass));
        }
        
        if (isEqualsAndHashCode) {
            addMethodIfAbsent(scriptClass, createEqualsMethod(classDecl, scriptClass));
            addMethodIfAbsent(scriptClass, createHashCodeMethod(classDecl, scriptClass));
        }
        
        if (isNoArgsConstructor) {
            addConstructorIfAbsent(scriptClass, createNoArgsConstructor(className, scriptClass));
        }
        
        if (isAllArgsConstructor) {
            addConstructorIfAbsent(scriptClass,
                createAllArgsConstructor(instanceFields, className, scriptClass));
        }
    }
    
    @Override
    public int getPriority() {
        return 100;
    }

    private List<FieldDeclaration> instanceFieldsOf(ClassDeclaration classDecl) {
        List<FieldDeclaration> fields = new ArrayList<>();
        for (FieldDeclaration field : classDecl.getFields()) {
            if ((field.getModifiers() & Modifier.STATIC) == 0) {
                fields.add(field);
            }
        }
        return fields;
    }

    /**
     * Registers the generated method only if an equal-signature method does not exist
     * yet. Processing both {@code @Data} and {@code @Getter}/{@code @Setter} (or a
     * manually written accessor) must not register the same method twice.
     */
    private void addMethodIfAbsent(ScriptClass scriptClass, ScriptMethod method) {
        for (ScriptMethod existing : scriptClass.getMethods(method.getName())) {
            if (ScriptClass.signaturesMatch(existing, method)) {
                return;
            }
        }
        scriptClass.addMethod(method);
    }

    private void addConstructorIfAbsent(ScriptClass scriptClass, ScriptMethod constructor) {
        for (ScriptMethod existing : scriptClass.getConstructors()) {
            if (ScriptClass.signaturesMatch(existing, constructor)) {
                return;
            }
        }
        scriptClass.addConstructor(constructor);
    }
    
    private ScriptMethod createGetterMethod(String fieldName, Type fieldType, ScriptClass declaringClass) {
        String methodName = "get" + Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
        if (isBooleanType(fieldType)) {
            methodName = "is" + Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
        }
        
        ScriptMethod method = new ScriptMethod(methodName, Modifier.PUBLIC, fieldType,
            new ArrayList<>(), false, null, declaringClass, false, false);
        method.setNativeImplementation((target, args) -> {
            RuntimeObject obj = (RuntimeObject) target;
            return obj.getField(fieldName);
        });
        return method;
    }
    
    private ScriptMethod createSetterMethod(String fieldName, Type fieldType, ScriptClass declaringClass) {
        String methodName = "set" + Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
        
        List<ParameterDeclaration> params = new ArrayList<>();
        params.add(new ParameterDeclaration(null, 0, fieldType, fieldName, false, new ArrayList<>()));
        
        ScriptMethod method = new ScriptMethod(methodName, Modifier.PUBLIC, 
            new Type(null, "void", new ArrayList<>(), 0, new ArrayList<>()),
            params, false, null, declaringClass, false, false);
        method.setNativeImplementation((target, args) -> {
            RuntimeObject obj = (RuntimeObject) target;
            Object value = args[0];
            obj.setField(fieldName, value);
            return null;
        });
        return method;
    }
    
    private ScriptMethod createToStringMethod(ClassDeclaration classDecl, ScriptClass declaringClass) {
        ScriptMethod method = new ScriptMethod("toString", Modifier.PUBLIC,
            new Type(null, "String", new ArrayList<>(), 0, new ArrayList<>()),
            new ArrayList<>(), false, null, declaringClass, false, false);
        method.setNativeImplementation((target, args) -> {
            RuntimeObject obj = (RuntimeObject) target;
            StringBuilder sb = new StringBuilder(classDecl.getName() + "(");
            boolean first = true;
            for (FieldDeclaration field : instanceFieldsOf(classDecl)) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(field.getName()).append("=")
                  .append(cn.langlang.javanter.runtime.DeepValues
                          .formatValue(obj.getField(field.getName())));
            }
            sb.append(")");
            return sb.toString();
        });
        return method;
    }
    
    private ScriptMethod createEqualsMethod(ClassDeclaration classDecl, ScriptClass declaringClass) {
        List<ParameterDeclaration> params = new ArrayList<>();
        params.add(new ParameterDeclaration(null, 0, 
            new Type(null, "Object", new ArrayList<>(), 0, new ArrayList<>()),
            "obj", false, new ArrayList<>()));
        
        ScriptMethod method = new ScriptMethod("equals", Modifier.PUBLIC,
            new Type(null, "boolean", new ArrayList<>(), 0, new ArrayList<>()),
            params, false, null, declaringClass, false, false);
        method.setNativeImplementation((target, args) -> {
            RuntimeObject self = (RuntimeObject) target;
            Object other = args[0];
            if (!(other instanceof RuntimeObject)) return false;
            RuntimeObject otherObj = (RuntimeObject) other;
            // ScriptClass is not a singleton (generic views, nested classes), so compare
            // logical class identity instead of object references.
            if (self.getScriptClass() == null || otherObj.getScriptClass() == null
                    || !self.getScriptClass().equals(otherObj.getScriptClass())) {
                return false;
            }
            for (FieldDeclaration field : instanceFieldsOf(classDecl)) {
                if (!cn.langlang.javanter.runtime.DeepValues.equals(
                        self.getField(field.getName()),
                        otherObj.getField(field.getName()))) {
                    return false;
                }
            }
            return true;
        });
        return method;
    }
    
    private ScriptMethod createHashCodeMethod(ClassDeclaration classDecl, ScriptClass declaringClass) {
        ScriptMethod method = new ScriptMethod("hashCode", Modifier.PUBLIC,
            new Type(null, "int", new ArrayList<>(), 0, new ArrayList<>()),
            new ArrayList<>(), false, null, declaringClass, false, false);
        method.setNativeImplementation((target, args) -> {
            RuntimeObject obj = (RuntimeObject) target;
            int hash = 1;
            for (FieldDeclaration field : instanceFieldsOf(classDecl)) {
                hash = 31 * hash + cn.langlang.javanter.runtime.DeepValues
                        .hashCode(obj.getField(field.getName()));
            }
            return hash;
        });
        return method;
    }
    
    /**
     * Generated no-arg constructor.
     *
     * <p>Note: like every native constructor in this interpreter it only initializes
     * fields; it does not emit an explicit {@code super(...)} call. The construction
     * chain still runs the superclass chain, but if the superclass has no no-arg
     * constructor the interpreter cannot report a compile error and skips it.</p>
     */
    private ScriptMethod createNoArgsConstructor(String className, ScriptClass declaringClass) {
        ScriptMethod method = new ScriptMethod(className, Modifier.PUBLIC,
            new Type(null, className, new ArrayList<>(), 0, new ArrayList<>()),
            new ArrayList<>(), false, null, declaringClass, true, false);
        method.setNativeImplementation((target, args) -> null);
        return method;
    }
    
    /**
     * Generated all-args constructor: assigns every instance field from the matching
     * parameter. Like {@link #createNoArgsConstructor}, it does not emit an explicit
     * {@code super(...)} call (see the note there).
     */
    private ScriptMethod createAllArgsConstructor(List<FieldDeclaration> instanceFields,
                                                  String className, ScriptClass declaringClass) {
        List<ParameterDeclaration> params = new ArrayList<>();
        for (FieldDeclaration field : instanceFields) {
            params.add(new ParameterDeclaration(null, 0, field.getType(), 
                field.getName(), false, new ArrayList<>()));
        }
        
        ScriptMethod method = new ScriptMethod(className, Modifier.PUBLIC,
            new Type(null, className, new ArrayList<>(), 0, new ArrayList<>()),
            params, false, null, declaringClass, true, false);
        method.setNativeImplementation((target, args) -> {
            RuntimeObject obj = (RuntimeObject) target;
            // target is passed separately; args contains only the declared parameters.
            for (int i = 0; i < instanceFields.size(); i++) {
                obj.setField(instanceFields.get(i).getName(), args[i]);
            }
            return null;
        });
        return method;
    }

    private boolean isBooleanType(Type fieldType) {
        return fieldType != null
                && fieldType.getArrayDimensions() == 0
                && "boolean".equals(fieldType.getName());
    }

}
