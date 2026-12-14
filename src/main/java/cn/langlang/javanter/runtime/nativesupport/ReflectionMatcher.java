package cn.langlang.javanter.runtime.nativesupport;

import cn.langlang.javanter.runtime.TypeConverter;
import cn.langlang.javanter.runtime.model.ScriptFunction;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;

/** Runtime overload resolution. Only the method index is shared between sessions. */
public final class ReflectionMatcher {
    private ReflectionMatcher() {}

    private enum Kind { ANY, STATIC, INSTANCE }
    private static final int INCOMPATIBLE = -1;
    private static final List<Class<?>> NUMERIC = List.of(byte.class, short.class, int.class, long.class,
            float.class, double.class);

    // ClassValue preserves class-loader identity and lets a closed host loader be reclaimed.
    private static final ClassValue<Map<String, Overloads>> METHODS = new ClassValue<>() {
        @Override protected Map<String, Overloads> computeValue(Class<?> type) {
            var names = new HashMap<String, List<Method>>();
            for (var method : type.getMethods()) add(names, method);
            for (var owner = type; owner != null; owner = owner.getSuperclass()) {
                for (var method : owner.getDeclaredMethods()) {
                    if (!Modifier.isPublic(method.getModifiers())) add(names, method);
                }
            }
            var index = new HashMap<String, Overloads>();
            names.forEach((name, methods) -> {
                methods.sort(Comparator.comparing(Method::toString));
                index.put(name, new Overloads(List.copyOf(methods)));
            });
            return Map.copyOf(index);
        }

        private void add(Map<String, List<Method>> names, Method method) {
            // Public bridges can be the only visible implementation (e.g. StringBuilder.charAt).
            if (Modifier.isPublic(method.getModifiers()) || !method.isSynthetic()) {
                names.computeIfAbsent(method.getName(), key -> new ArrayList<>()).add(method);
            }
        }
    };

    // A single immutable entry per method name. Never retain argument values, callbacks or
    // classes from another loader. Only the static/instance paths use these visibility rules.
    private record Match(Kind kind, Class<?> first, Class<?> second, Method method) {}

    private static final class Overloads {
        final List<Method> methods;
        volatile Match last;

        Overloads(List<Method> methods) { this.methods = methods; }
    }

    private static Class<?> stableType(List<Object> args, int index) {
        if (index >= args.size()) return void.class;
        var value = args.get(index);
        // A one-character string can also match char, unlike other strings.
        if (value == null || value instanceof String s && s.length() == 1) return null;
        return value.getClass().getClassLoader() == null ? value.getClass() : null;
    }

    public static Method findBestMatch(Class<?> type, String name, List<Object> args) {
        return findBestMatch(type, name, args, false);
    }

    public static Method findBestMatch(Class<?> type, String name, List<Object> args, boolean nonPublic) {
        return match(type, name, args, nonPublic, false, Kind.ANY);
    }

    static Method findStatic(Class<?> type, String name, List<Object> args) {
        return match(type, name, args, true, true, Kind.STATIC);
    }

    static Method findInstance(Class<?> type, String name, List<Object> args) {
        return match(type, name, args, true, true, Kind.INSTANCE);
    }

    private static Method match(Class<?> type, String name, List<Object> args, boolean nonPublic,
                                boolean callbacks, Kind kind) {
        var overloads = METHODS.get(type).get(name);
        if (overloads == null) return null;
        Class<?> first = null, second = null;
        if (kind != Kind.ANY && args != null && args.size() <= 2) {
            first = stableType(args, 0);
            second = stableType(args, 1);
            var hit = overloads.last;
            if (hit != null && kind == hit.kind && first == hit.first && second == hit.second) return hit.method;
        }
        var selection = new Selection<Method>(args, callbacks);
        for (var method : overloads.methods) {
            int flags = method.getModifiers();
            if (!nonPublic && !Modifier.isPublic(flags)) continue;
            if (kind != Kind.ANY && Modifier.isStatic(flags) != (kind == Kind.STATIC)) continue;
            selection.consider(method);
        }
        if (first != null && second != null && selection.best != null) {
            overloads.last = new Match(kind, first, second, selection.best);
        }
        return selection.best;
    }

    public static Constructor<?> findBestConstructor(Class<?> type, List<Object> args) {
        return findBestConstructor(type, args, false);
    }

    static Constructor<?> findBestConstructor(Class<?> type, List<Object> args, boolean callbacks) {
        var selection = new Selection<Constructor<?>>(args, callbacks);
        var constructors = type.getDeclaredConstructors();
        Arrays.sort(constructors, Comparator.comparing(Constructor::toString));
        for (var constructor : constructors) selection.consider(constructor);
        return selection.best;
    }

    /** Prefer fixed arity, then the least conversion cost. Signature order resolves unrelated ties. */
    private static final class Selection<T extends Executable> {
        private final List<Object> args;
        private final boolean callbacks;
        private T best;
        private int bestCost = Integer.MAX_VALUE;

        Selection(List<Object> args, boolean callbacks) {
            this.args = args == null ? List.of() : args;
            this.callbacks = callbacks;
        }

        void consider(T member) {
            var types = member.getParameterTypes();
            int fixed = types.length - (member.isVarArgs() ? 1 : 0);
            if (args.size() < fixed || !member.isVarArgs() && args.size() != fixed) return;
            int cost = 0;
            for (int i = 0; i < fixed; i++) {
                int next = conversion(args.get(i), types[i], callbacks);
                if (next == INCOMPATIBLE) return;
                cost += next;
            }
            if (member.isVarArgs()) {
                Class<?> array = types[fixed];
                if (args.size() == types.length && array.isInstance(args.get(fixed))) {
                    cost += 1;
                } else {
                    cost += 100 * (args.size() + 1);
                    for (int i = fixed; i < args.size(); i++) {
                        Object value = args.get(i);
                        int next = conversion(value, array.getComponentType(), callbacks);
                        if (next == INCOMPATIBLE && args.size() == types.length) next = conversion(value, array, callbacks);
                        if (next == INCOMPATIBLE) return;
                        cost += next;
                    }
                }
            }
            if (cost < bestCost || cost == bestCost && preferred(member, best)) {
                bestCost = cost;
                best = member;
            }
        }
    }

    private static boolean preferred(Executable candidate, Executable current) {
        if (candidate.isSynthetic() != current.isSynthetic()) return !candidate.isSynthetic();
        var a = candidate.getParameterTypes();
        var b = current.getParameterTypes();
        if (a.length == b.length) {
            boolean narrower = false;
            boolean wider = false;
            for (int i = 0; i < a.length; i++) {
                if (a[i] == b[i]) continue;
                narrower |= b[i].isAssignableFrom(a[i]);
                wider |= a[i].isAssignableFrom(b[i]);
            }
            if (narrower != wider) return narrower;
        }
        if (candidate.getDeclaringClass() != current.getDeclaringClass()) {
            if (current.getDeclaringClass().isAssignableFrom(candidate.getDeclaringClass())) return true;
            if (candidate.getDeclaringClass().isAssignableFrom(current.getDeclaringClass())) return false;
        }
        return candidate.toString().compareTo(current.toString()) < 0;
    }

    private static int conversion(Object value, Class<?> type, boolean callbacks) {
        if (value == null) return type.isPrimitive() ? INCOMPATIBLE : 0;
        if (type == value.getClass()) return 0;
        if (TypeConverter.wrap(type) == value.getClass()) return 1;
        if (callbacks && value instanceof ScriptFunction && LambdaSupport.isFunctional(type)) return 2;
        if (type.isInstance(value)) return type == Object.class ? 15 : 10;
        if (type.isArray() && (value instanceof List<?> || value.getClass().isArray())) return 20;
        if (type == char.class && (value instanceof Number || value instanceof String s && s.length() == 1)) return 25;
        if (!(value instanceof Number || value instanceof Character && type.isPrimitive())) return INCOMPATIBLE;
        int target = NUMERIC.indexOf(TypeConverter.unwrap(type));
        if (target < 0) return INCOMPATIBLE;
        int source = value instanceof Character ? 1 : NUMERIC.indexOf(TypeConverter.unwrap(value.getClass()));
        if (source < 0 || source > target || value instanceof Character && target < 2) return 30;
        return 2 + target - source;
    }
}
