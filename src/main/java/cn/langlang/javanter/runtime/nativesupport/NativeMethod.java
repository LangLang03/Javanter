package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.ast.declaration.ParameterDeclaration;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.runtime.model.ScriptClass;
import cn.langlang.javanter.runtime.model.ScriptMethod;
import cn.langlang.javanter.ast.misc.Modifier;
import java.util.*;
import java.util.function.BiFunction;

public class NativeMethod extends ScriptMethod {
    private final BiFunction<Object, Object[], Object> nativeImplementation;
    
    public NativeMethod(String name, int modifiers, Type returnType,
                       List<ParameterDeclaration> parameters, boolean isVarArgs,
                       ScriptClass declaringClass, boolean isConstructor,
                       BiFunction<Object, Object[], Object> nativeImplementation) {
        super(name, modifiers, returnType, parameters, isVarArgs, null, declaringClass, isConstructor, false);
        this.nativeImplementation = nativeImplementation;
    }
    
    public BiFunction<Object, Object[], Object> getNativeImplementation() {
        return nativeImplementation;
    }
    
    public static NativeMethod create(String name, int modifiers, String returnType,
                                     String[] paramTypes, String[] paramNames,
                                     ScriptClass declaringClass,
                                     BiFunction<Object, Object[], Object> implementation) {
        List<ParameterDeclaration> params = new ArrayList<>();
        if (paramTypes != null && paramNames != null) {
            for (int i = 0; i < paramTypes.length; i++) {
                Type paramType = new Type(null, paramTypes[i], new ArrayList<>(), 0, new ArrayList<>());
                params.add(new ParameterDeclaration(null, 0, paramType, paramNames[i], false, new ArrayList<>()));
            }
        }
        
        Type retType = new Type(null, returnType, new ArrayList<>(), 0, new ArrayList<>());
        
        return new NativeMethod(name, modifiers, retType, params, false, declaringClass, false, implementation);
    }
    
    public static NativeMethod createVarArgs(String name, int modifiers, String returnType,
                                            ScriptClass declaringClass,
                                            BiFunction<Object, Object[], Object> implementation) {
        List<ParameterDeclaration> params = new ArrayList<>();
        Type varArgType = new Type(null, "Object", new ArrayList<>(), 1, new ArrayList<>());
        params.add(new ParameterDeclaration(null, 0, varArgType, "args", true, new ArrayList<>()));
        
        Type retType = new Type(null, returnType, new ArrayList<>(), 0, new ArrayList<>());
        
        return new NativeMethod(name, modifiers, retType, params, true, declaringClass, false, implementation);
    }
    
    public static NativeMethod createStatic(String name, int modifiers, String returnType,
                                           String[] paramTypes, String[] paramNames,
                                           ScriptClass declaringClass,
                                           BiFunction<Object, Object[], Object> implementation) {
        return create(name, modifiers | Modifier.STATIC, returnType, paramTypes, paramNames, declaringClass, implementation);
    }
}
