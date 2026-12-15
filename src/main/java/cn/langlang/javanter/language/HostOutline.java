package cn.langlang.javanter.language;

import cn.langlang.javanter.language.LanguageService.HostSymbol;
import java.lang.reflect.*;
import java.util.*;
import static java.lang.reflect.Modifier.*;

/** Read-only source outline from runtime metadata. Never invokes methods or reads field values. */
public record HostOutline(String title, String source, int row) {
    public static HostOutline generate(HostSymbol symbol) {
        Class<?> cls = symbol.owner();
        List<String> lines = new ArrayList<>();
        int dot = cls.getName().lastIndexOf('.');
        if (dot >= 0) {
            lines.add("package " + cls.getName().substring(0,dot) + ";");
            lines.add("");
        }
        int row = lines.size();
        String kind = cls.isAnnotation() ? "@interface " : cls.isInterface() ? "interface " : cls.isEnum() ? "enum " : "class ";
        int flags = cls.getModifiers() & (PUBLIC | PROTECTED | STATIC | FINAL | ABSTRACT);
        if (cls.isInterface() || cls.isEnum()) flags &= ~(FINAL | ABSTRACT);
        String header = modifiers(flags) + kind + cls.getSimpleName() + variables(cls.getTypeParameters());
        if (cls.getSuperclass()!=null && cls.getSuperclass()!=Object.class && !cls.isEnum())
            header += " extends " + type(cls.getGenericSuperclass());
        if (!cls.isAnnotation() && cls.getInterfaces().length>0)
            header += (cls.isInterface()?" extends ":" implements ") + types(cls.getGenericInterfaces(),", ");
        lines.add(header + " {");
        int headerRow = row;
        var fields = cls.getDeclaredFields();
        Arrays.sort(fields,Comparator.comparing(Field::getName));
        for (var field:fields) {
            if (!visible(field)) continue;
            if (field.getName().equals(symbol.field())) row = lines.size();
            lines.add("    " + modifiers(field.getModifiers() & fieldModifiers()) + type(field.getGenericType())
                    + " " + field.getName() + ";");
        }
        var members = new ArrayList<Executable>();
        Collections.addAll(members,cls.getDeclaredConstructors());
        Collections.addAll(members,cls.getDeclaredMethods());
        members.removeIf(m -> !visible(m) || m instanceof Method method && method.isBridge());
        members.sort(Comparator.comparing((Executable m) -> m instanceof Method ? m.getName() : "")
                .thenComparing(m -> Arrays.toString(m.getParameterTypes())));
        if (lines.size()>headerRow+1 && !members.isEmpty()) lines.add("");
        boolean constructors = false;
        for (var member:members) {
            if (member instanceof Constructor<?>) constructors = true;
            else if (constructors) { lines.add(""); constructors = false; }
            if (member.equals(symbol.method())) row = lines.size();
            lines.add("    " + signature(member));
        }
        lines.add("}");
        return new HostOutline(cls.getSimpleName()+".java",String.join("\n",lines),row);
    }

    private static boolean visible(Member m) {
        return !m.isSynthetic() && (isPublic(m.getModifiers()) || isProtected(m.getModifiers()));
    }
    private static String signature(Executable e) {
        String result = modifiers(e.getModifiers() & methodModifiers());
        if (e.getTypeParameters().length>0) result += variables(e.getTypeParameters())+" ";
        if (e instanceof Method m) result += type(m.getGenericReturnType())+" "+m.getName();
        else result += e.getDeclaringClass().getSimpleName();
        StringJoiner parameters = new StringJoiner(", ","(",")");
        var params = e.getGenericParameterTypes();
        for (int i=0;i<params.length;i++) {
            String param = type(params[i]);
            if (e.isVarArgs() && i==params.length-1 && param.endsWith("[]")) param = param.substring(0,param.length()-2)+"...";
            parameters.add(param+" arg"+i);
        }
        result += parameters;
        if (e.getExceptionTypes().length>0) result += " throws "+types(e.getGenericExceptionTypes(),", ");
        return result+";";
    }
    private static String modifiers(int flags) { return flags==0 ? "" : Modifier.toString(flags)+" "; }
    private static String type(Type type) { return TypeRef.reflect(type).display(true); }
    private static String types(Type[] types,String sep) {
        var names = new StringJoiner(sep);
        for (Type t:types) names.add(type(t));
        return names.toString();
    }
    private static String variables(TypeVariable<?>[] variables) {
        var names = new StringJoiner(", ","<",">").setEmptyValue("");
        for (var v:variables) {
            var bounds = types(v.getBounds()," & ");
            names.add(v.getName() + (bounds.equals("Object") ? "" : " extends "+bounds));
        }
        return names.toString();
    }
}
