package cn.langlang.javanter.annotation;

import cn.langlang.javanter.interpreter.Interpreter;
import cn.langlang.javanter.runtime.environment.Environment;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptField;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.misc.Annotation;
import java.util.*;

public class ProcessingEnvironment {
    private final Interpreter interpreter;
    private final Environment globalEnv;
    private final Map<String, ScriptClass> classes;
    private final Map<String, AbstractAnnotationProcessor> processorRegistry;
    private final List<AbstractAnnotationProcessor> orderedProcessors;
    
    public ProcessingEnvironment(Interpreter interpreter, Environment globalEnv) {
        this.interpreter = interpreter;
        this.globalEnv = globalEnv;
        this.classes = new HashMap<>();
        this.processorRegistry = new HashMap<>();
        this.orderedProcessors = new ArrayList<>();
    }
    
    public Interpreter getInterpreter() {
        return interpreter;
    }
    
    public Environment getGlobalEnv() {
        return globalEnv;
    }
    
    public ScriptClass getClass(String name) {
        return globalEnv.getClass(name);
    }
    
    public void registerClass(String name, ScriptClass scriptClass) {
        globalEnv.defineClass(name, scriptClass);
        classes.put(name, scriptClass);
    }
    
    public void registerProcessor(AbstractAnnotationProcessor processor) {
        String fullName = processor.getFullName();
        processorRegistry.put(fullName, processor);
        orderedProcessors.add(processor);
        orderedProcessors.sort((a, b) -> Integer.compare(b.getPriority(), a.getPriority()));
    }
    
    public void unregisterProcessor(String name) {
        AbstractAnnotationProcessor processor = processorRegistry.remove(name);
        if (processor != null) {
            orderedProcessors.remove(processor);
        }
    }
    
    public void unregisterProcessor(AbstractAnnotationProcessor processor) {
        unregisterProcessor(processor.getFullName());
    }
    
    public AbstractAnnotationProcessor getProcessor(String name) {
        return processorRegistry.get(name);
    }
    
    public List<AbstractAnnotationProcessor> getProcessors() {
        return new ArrayList<>(orderedProcessors);
    }
    
    public List<AbstractAnnotationProcessor> getProcessorsForAnnotation(String annotationName) {
        List<AbstractAnnotationProcessor> result = new ArrayList<>();
        for (AbstractAnnotationProcessor processor : orderedProcessors) {
            if (processor.supportsAnnotation(annotationName)) {
                result.add(processor);
            }
        }
        return result;
    }
    
    public List<AbstractAnnotationProcessor> getProcessorsForElement(int elementKind) {
        List<AbstractAnnotationProcessor> result = new ArrayList<>();
        for (AbstractAnnotationProcessor processor : orderedProcessors) {
            if (processor.supportsElement(elementKind)) {
                result.add(processor);
            }
        }
        return result;
    }
    
    public List<AbstractAnnotationProcessor> getProcessorsForAnnotationAndElement(
            String annotationName, int elementKind) {
        List<AbstractAnnotationProcessor> result = new ArrayList<>();
        for (AbstractAnnotationProcessor processor : orderedProcessors) {
            if (processor.supportsAnnotation(annotationName) &&
                processor.supportsElement(elementKind)) {
                result.add(processor);
            }
        }
        return result;
    }
    
    public void addMethodToClass(String className, ScriptMethod method) {
        ScriptClass scriptClass = globalEnv.getClass(className);
        if (scriptClass != null) {
            scriptClass.addMethod(method);
        }
    }
    
    public void addFieldToClass(String className, ScriptField field) {
        ScriptClass scriptClass = globalEnv.getClass(className);
        if (scriptClass != null) {
            scriptClass.addField(field);
        }
    }
    
    public List<ScriptField> getFields(String className) {
        ScriptClass scriptClass = globalEnv.getClass(className);
        if (scriptClass != null) {
            return new ArrayList<>(scriptClass.getFields().values());
        }
        return new ArrayList<>();
    }
    
    public List<ScriptMethod> getMethods(String className) {
        ScriptClass scriptClass = globalEnv.getClass(className);
        if (scriptClass != null) {
            List<ScriptMethod> allMethods = new ArrayList<>();
            for (List<ScriptMethod> methodList : scriptClass.getMethods().values()) {
                allMethods.addAll(methodList);
            }
            return allMethods;
        }
        return new ArrayList<>();
    }
    
    public void invokeProcessorsForClass(ClassDeclaration classDecl, ScriptClass scriptClass) {
        ProcessingContext context = new ProcessingContext(
            ProcessingContext.TYPE, classDecl, null, null, scriptClass, this);
        
        // Deduplicate by annotation *instance* (identity), not by type name:
        // repeatable annotations of the same type must all be processed, while a
        // second pass over the same AST node must not register members twice.
        Set<Annotation> processedAnnotations =
            Collections.newSetFromMap(new IdentityHashMap<>());
        for (Annotation ann : classDecl.getAnnotations()) {
            if (!processedAnnotations.add(ann)) {
                continue;
            }
            List<AbstractAnnotationProcessor> processors =
                getProcessorsForAnnotationAndElement(ann.getTypeName(), ProcessingContext.TYPE);
            for (AbstractAnnotationProcessor processor : processors) {
                ProcessingContext annContext = new ProcessingContext(
                    ProcessingContext.TYPE, classDecl, null, ann, scriptClass, this);
                processor.onStart(annContext);
                processor.process(annContext);
                processor.onEnd(annContext);
            }
        }
    }
    
    public void invokeProcessorsForMethod(MethodDeclaration method, ScriptClass scriptClass) {
        ProcessingContext context = new ProcessingContext(
            ProcessingContext.METHOD, method, null, null, scriptClass, this);
        
        for (Annotation ann : method.getAnnotations()) {
            List<AbstractAnnotationProcessor> processors =
                getProcessorsForAnnotationAndElement(ann.getTypeName(), ProcessingContext.METHOD);
            for (AbstractAnnotationProcessor processor : processors) {
                ProcessingContext annContext = new ProcessingContext(
                    ProcessingContext.METHOD, method, null, ann, scriptClass, this);
                processor.onStart(annContext);
                processor.process(annContext);
                processor.onEnd(annContext);
            }
        }
    }
    
    public void invokeProcessorsForField(FieldDeclaration field, ScriptClass scriptClass) {
        ProcessingContext context = new ProcessingContext(
            ProcessingContext.FIELD, field, null, null, scriptClass, this);
        
        for (Annotation ann : field.getAnnotations()) {
            List<AbstractAnnotationProcessor> processors =
                getProcessorsForAnnotationAndElement(ann.getTypeName(), ProcessingContext.FIELD);
            for (AbstractAnnotationProcessor processor : processors) {
                ProcessingContext annContext = new ProcessingContext(
                    ProcessingContext.FIELD, field, null, ann, scriptClass, this);
                processor.onStart(annContext);
                processor.process(annContext);
                processor.onEnd(annContext);
            }
        }
    }
    
    /** Element kinds; values are defined once in {@link ProcessingContext}. */
    public static class Element {
        public static final int TYPE = ProcessingContext.TYPE;
        public static final int FIELD = ProcessingContext.FIELD;
        public static final int METHOD = ProcessingContext.METHOD;
        public static final int PARAMETER = ProcessingContext.PARAMETER;
        public static final int CONSTRUCTOR = ProcessingContext.CONSTRUCTOR;
        public static final int LOCAL_VARIABLE = ProcessingContext.LOCAL_VARIABLE;
        public static final int ANNOTATION_TYPE = ProcessingContext.ANNOTATION_TYPE;
        public static final int PACKAGE = ProcessingContext.PACKAGE;
        public static final int TYPE_PARAMETER = ProcessingContext.TYPE_PARAMETER;
        public static final int TYPE_USE = ProcessingContext.TYPE_USE;
        
        private final int kind;
        private final Object element;
        
        public Element(int kind, Object element) {
            this.kind = kind;
            this.element = element;
        }
        
        public int getKind() {
            return kind;
        }
        
        public Object getElement() {
            return element;
        }
        
        public String getKindName() {
            switch (kind) {
                case TYPE: return "TYPE";
                case FIELD: return "FIELD";
                case METHOD: return "METHOD";
                case PARAMETER: return "PARAMETER";
                case CONSTRUCTOR: return "CONSTRUCTOR";
                case LOCAL_VARIABLE: return "LOCAL_VARIABLE";
                case ANNOTATION_TYPE: return "ANNOTATION_TYPE";
                case PACKAGE: return "PACKAGE";
                case TYPE_PARAMETER: return "TYPE_PARAMETER";
                case TYPE_USE: return "TYPE_USE";
                default: return "UNKNOWN";
            }
        }
    }
}