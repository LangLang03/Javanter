package cn.langlang.javanter.runtime.nativesupport;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.stream.*;

/** Registers built-in handlers for host classes and interfaces. */
class NativeMethodRegistrar {
    private final NativeMethodRegistry registry;
    private final LambdaSupport lambdaSupport;

    NativeMethodRegistrar(NativeMethodRegistry registry, LambdaSupport lambdaSupport) {
        this.registry = registry;
        this.lambdaSupport = lambdaSupport;
    }

    void registerAll() {
        registerStringMethods();
        registerListMethods();
        registerSetMethods();
        registerMapMethods();
        registerStreamMethods();
        registerOptionalMethods();
        registerPrimitiveMethods();
        registerThrowableMethods();
        registerIOClasses();
        registerNetworkClasses();
    }

    private void registerStringMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> stringMethods = new HashMap<>();

        stringMethods.put("length", (target, name, args) -> ((String) target).length());
        stringMethods.put("charAt", (target, name, args) -> ((String) target).charAt((Integer) args.get(0)));
        stringMethods.put("substring", (target, name, args) -> {
            String str = (String) target;
            if (args.size() == 1) return str.substring((Integer) args.get(0));
            return str.substring((Integer) args.get(0), (Integer) args.get(1));
        });
        stringMethods.put("indexOf", (target, name, args) -> {
            String str = (String) target;
            Object needle = args.get(0);
            int fromIndex = args.size() > 1 ? ((Number) args.get(1)).intValue() : 0;
            if (needle instanceof Character) {
                return str.indexOf((char) (Character) needle, fromIndex);
            }
            if (needle instanceof Number) {
                return str.indexOf(((Number) needle).intValue(), fromIndex);
            }
            return str.indexOf(String.valueOf(needle), fromIndex);
        });
        stringMethods.put("lastIndexOf", (target, name, args) -> {
            String str = (String) target;
            Object needle = args.get(0);
            if (needle instanceof Character) {
                return str.lastIndexOf((char) (Character) needle);
            }
            if (needle instanceof Number) {
                return str.lastIndexOf(((Number) needle).intValue());
            }
            return str.lastIndexOf(String.valueOf(needle));
        });
        stringMethods.put("contains", (target, name, args) -> ((String) target).contains(String.valueOf(args.get(0))));
        stringMethods.put("startsWith", (target, name, args) -> ((String) target).startsWith((String) args.get(0)));
        stringMethods.put("endsWith", (target, name, args) -> ((String) target).endsWith((String) args.get(0)));
        stringMethods.put("trim", (target, name, args) -> ((String) target).trim());
        stringMethods.put("strip", (target, name, args) -> ((String) target).strip());
        stringMethods.put("toLowerCase", (target, name, args) -> ((String) target).toLowerCase());
        stringMethods.put("toUpperCase", (target, name, args) -> ((String) target).toUpperCase());
        stringMethods.put("replace", (target, name, args) -> {
            String str = (String) target;
            Object from = args.get(0);
            Object to = args.get(1);
            // Both the char and the CharSequence overloads exist in Java; the interpreter
            // must pick based on the argument kinds instead of blindly casting.
            if (from instanceof Character && to instanceof Character) {
                return str.replace((char) (Character) from, (char) (Character) to);
            }
            return str.replace(String.valueOf(from), String.valueOf(to));
        });
        stringMethods.put("split", (target, name, args) -> ((String) target).split((String) args.get(0)));
        stringMethods.put("equals", (target, name, args) -> ((String) target).equals(args.get(0)));
        stringMethods.put("equalsIgnoreCase", (target, name, args) -> ((String) target).equalsIgnoreCase((String) args.get(0)));
        stringMethods.put("compareTo", (target, name, args) -> ((String) target).compareTo((String) args.get(0)));
        stringMethods.put("compareToIgnoreCase", (target, name, args) -> ((String) target).compareToIgnoreCase((String) args.get(0)));
        stringMethods.put("isEmpty", (target, name, args) -> ((String) target).isEmpty());
        stringMethods.put("concat", (target, name, args) -> ((String) target).concat((String) args.get(0)));
        stringMethods.put("getBytes", (target, name, args) -> ((String) target).getBytes());
        stringMethods.put("toCharArray", (target, name, args) -> ((String) target).toCharArray());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : stringMethods.entrySet()) {
            registry.registerMethod(String.class, entry.getKey(), entry.getValue());
        }
    }

    // Host collection element types are erased. Keep unchecked writes at the interop boundary.
    @SuppressWarnings("unchecked")
    private static boolean add(Object target, Object value) {
        return ((Collection<Object>) target).add(value);
    }

    @SuppressWarnings("unchecked")
    private static Object put(Object target, Object key, Object value) {
        return ((Map<Object, Object>) target).put(key, value);
    }

    private void registerListMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> listMethods = new HashMap<>();

        listMethods.put("get", (target, name, args) -> ((List<?>) target).get((Integer) args.get(0)));
        listMethods.put("add", (target, name, args) -> { return add(target, args.get(0)); });
        listMethods.put("remove", (target, name, args) -> {
            List<?> list = (List<?>) target;
            if (args.get(0) instanceof Integer) {
                return list.remove((int) args.get(0));
            }
            return ((List<?>) target).remove(args.get(0));
        });
        listMethods.put("size", (target, name, args) -> ((List<?>) target).size());
        listMethods.put("isEmpty", (target, name, args) -> ((List<?>) target).isEmpty());
        listMethods.put("contains", (target, name, args) -> ((List<?>) target).contains(args.get(0)));
        listMethods.put("clear", (target, name, args) -> { ((List<?>) target).clear(); return null; });
        listMethods.put("forEach", (target, name, args) -> {
            Object consumer = args.get(0);
            for (Object elem : (List<?>) target) {
                lambdaSupport.apply(consumer, elem);
            }
            return null;
        });
        listMethods.put("stream", (target, name, args) -> ((List<?>) target).stream());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : listMethods.entrySet()) {
            registry.registerMethod(List.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerSetMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> setMethods = new HashMap<>();

        setMethods.put("add", (target, name, args) -> add(target, args.get(0)));
        setMethods.put("contains", (target, name, args) -> ((Set<?>) target).contains(args.get(0)));
        setMethods.put("remove", (target, name, args) -> ((Set<?>) target).remove(args.get(0)));
        setMethods.put("size", (target, name, args) -> ((Set<?>) target).size());
        setMethods.put("isEmpty", (target, name, args) -> ((Set<?>) target).isEmpty());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : setMethods.entrySet()) {
            registry.registerMethod(Set.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerMapMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> mapMethods = new HashMap<>();

        mapMethods.put("get", (target, name, args) -> ((Map<?, ?>) target).get(args.get(0)));
        mapMethods.put("put", (target, name, args) -> put(target, args.get(0), args.get(1)));
        mapMethods.put("containsKey", (target, name, args) -> ((Map<?, ?>) target).containsKey(args.get(0)));
        mapMethods.put("keySet", (target, name, args) -> ((Map<?, ?>) target).keySet());
        mapMethods.put("values", (target, name, args) -> ((Map<?, ?>) target).values());
        mapMethods.put("size", (target, name, args) -> ((Map<?, ?>) target).size());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : mapMethods.entrySet()) {
            registry.registerMethod(Map.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerStreamMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> streamMethods = new HashMap<>();

        streamMethods.put("forEach", (target, name, args) -> {
            Object consumer = args.get(0);
            ((Stream<?>) target).forEach(elem ->
                    lambdaSupport.apply(consumer, elem));
            return null;
        });
        streamMethods.put("map", (target, name, args) -> {
            Object mapper = args.get(0);
            return ((Stream<?>) target).map(elem ->
                    lambdaSupport.apply(mapper, elem));
        });
        streamMethods.put("filter", (target, name, args) -> {
            Object predicate = args.get(0);
            return ((Stream<?>) target).filter(elem ->
                    Boolean.TRUE.equals(lambdaSupport.apply(predicate, elem)));
        });
        streamMethods.put("collect", (target, name, args) -> {
            Object collector = args.get(0);
            if (collector instanceof java.util.stream.Collector) {
                @SuppressWarnings("unchecked")
                java.util.stream.Collector<Object, ?, ?> c = (java.util.stream.Collector<Object, ?, ?>) collector;
                return ((Stream<?>) target).collect(c);
            }
            if (collector instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) collector;
                if (map.containsKey("type")) {
                    String type = (String) map.get("type");
                    if (type.equals("toList")) {
                        return ((Stream<?>) target).collect(Collectors.toList());
                    } else if (type.equals("toSet")) {
                        return ((Stream<?>) target).collect(Collectors.toSet());
                    }
                }
            }
            return null;
        });
        streamMethods.put("count", (target, name, args) -> ((Stream<?>) target).count());
        streamMethods.put("findFirst", (target, name, args) -> ((Stream<?>) target).findFirst());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : streamMethods.entrySet()) {
            registry.registerMethod(Stream.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerOptionalMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> optionalMethods = new HashMap<>();

        optionalMethods.put("isPresent", (target, name, args) -> ((Optional<?>) target).isPresent());
        optionalMethods.put("get", (target, name, args) -> ((Optional<?>) target).get());
        optionalMethods.put("orElse", (target, name, args) -> {
            @SuppressWarnings("unchecked")
            Optional<Object> opt = (Optional<Object>) target;
            return opt.orElse(args.get(0));
        });
        optionalMethods.put("ifPresent", (target, name, args) -> {
            Object consumer = args.get(0);
            ((Optional<?>) target).ifPresent(elem ->
                    lambdaSupport.apply(consumer, elem));
            return null;
        });
        optionalMethods.put("map", (target, name, args) -> {
            Object mapper = args.get(0);
            return ((Optional<?>) target).map(elem ->
                    lambdaSupport.apply(mapper, elem));
        });

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : optionalMethods.entrySet()) {
            registry.registerMethod(Optional.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerPrimitiveMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> integerMethods = new HashMap<>();
        integerMethods.put("intValue", (target, name, args) -> ((Integer) target).intValue());
        integerMethods.put("longValue", (target, name, args) -> ((Integer) target).longValue());
        integerMethods.put("doubleValue", (target, name, args) -> ((Integer) target).doubleValue());
        integerMethods.put("floatValue", (target, name, args) -> ((Integer) target).floatValue());
        integerMethods.put("shortValue", (target, name, args) -> ((Integer) target).shortValue());
        integerMethods.put("byteValue", (target, name, args) -> ((Integer) target).byteValue());
        integerMethods.put("compareTo", (target, name, args) -> ((Integer) target).compareTo((Integer) args.get(0)));
        integerMethods.put("toString", (target, name, args) -> ((Integer) target).toString());
        integerMethods.put("equals", (target, name, args) -> ((Integer) target).equals(args.get(0)));
        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : integerMethods.entrySet()) {
            registry.registerMethod(Integer.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> longMethods = new HashMap<>();
        longMethods.put("intValue", (target, name, args) -> ((Long) target).intValue());
        longMethods.put("longValue", (target, name, args) -> ((Long) target).longValue());
        longMethods.put("doubleValue", (target, name, args) -> ((Long) target).doubleValue());
        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : longMethods.entrySet()) {
            registry.registerMethod(Long.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> doubleMethods = new HashMap<>();
        doubleMethods.put("intValue", (target, name, args) -> ((Double) target).intValue());
        doubleMethods.put("longValue", (target, name, args) -> ((Double) target).longValue());
        doubleMethods.put("doubleValue", (target, name, args) -> ((Double) target).doubleValue());
        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : doubleMethods.entrySet()) {
            registry.registerMethod(Double.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> floatMethods = new HashMap<>();
        floatMethods.put("intValue", (target, name, args) -> ((Float) target).intValue());
        floatMethods.put("floatValue", (target, name, args) -> ((Float) target).floatValue());
        floatMethods.put("doubleValue", (target, name, args) -> ((Float) target).doubleValue());
        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : floatMethods.entrySet()) {
            registry.registerMethod(Float.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> charMethods = new HashMap<>();
        charMethods.put("charValue", (target, name, args) -> ((Character) target).charValue());
        charMethods.put("compareTo", (target, name, args) -> ((Character) target).compareTo((Character) args.get(0)));
        charMethods.put("equals", (target, name, args) -> ((Character) target).equals(args.get(0)));
        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : charMethods.entrySet()) {
            registry.registerMethod(Character.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> boolMethods = new HashMap<>();
        boolMethods.put("booleanValue", (target, name, args) -> ((Boolean) target).booleanValue());
        boolMethods.put("compareTo", (target, name, args) -> ((Boolean) target).compareTo((Boolean) args.get(0)));
        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : boolMethods.entrySet()) {
            registry.registerMethod(Boolean.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerThrowableMethods() {
        Map<String, NativeMethodRegistry.MethodHandler> throwableMethods = new HashMap<>();

        throwableMethods.put("getMessage", (target, name, args) -> ((Throwable) target).getMessage());
        throwableMethods.put("getLocalizedMessage", (target, name, args) -> ((Throwable) target).getLocalizedMessage());
        throwableMethods.put("getCause", (target, name, args) -> ((Throwable) target).getCause());
        throwableMethods.put("printStackTrace", (target, name, args) -> { ((Throwable) target).printStackTrace(); return null; });
        throwableMethods.put("toString", (target, name, args) -> ((Throwable) target).toString());
        throwableMethods.put("fillInStackTrace", (target, name, args) -> ((Throwable) target).fillInStackTrace());
        throwableMethods.put("getStackTrace", (target, name, args) -> ((Throwable) target).getStackTrace());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : throwableMethods.entrySet()) {
            registry.registerMethod(Throwable.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerIOClasses() {
        Map<String, NativeMethodRegistry.MethodHandler> printStreamMethods = new HashMap<>();

        printStreamMethods.put("println", (target, name, args) -> {
            java.io.PrintStream ps = (java.io.PrintStream) target;
            if (args.isEmpty()) {
                ps.println();
            } else {
                ps.println(args.get(0));
            }
            return null;
        });
        printStreamMethods.put("print", (target, name, args) -> {
            ((java.io.PrintStream) target).print(args.get(0));
            return null;
        });
        printStreamMethods.put("printf", (target, name, args) -> {
            Object[] formatArgs = args.subList(1, args.size()).toArray();
            return ((java.io.PrintStream) target).printf((String) args.get(0), formatArgs);
        });
        printStreamMethods.put("flush", (target, name, args) -> {
            ((java.io.PrintStream) target).flush();
            return null;
        });

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : printStreamMethods.entrySet()) {
            registry.registerMethod(java.io.PrintStream.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> inputStreamMethods = new HashMap<>();
        inputStreamMethods.put("read", (target, name, args) -> {
            java.io.InputStream is = (java.io.InputStream) target;
            try {
                if (args.isEmpty()) {
                    return is.read();
                } else if (args.size() == 1 && args.get(0) instanceof byte[]) {
                    return is.read((byte[]) args.get(0));
                } else if (args.size() == 3 && args.get(0) instanceof byte[]) {
                    return is.read((byte[]) args.get(0), (Integer) args.get(1), (Integer) args.get(2));
                }
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            return null;
        });
        inputStreamMethods.put("available", (target, name, args) -> {
            try { return ((java.io.InputStream) target).available(); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        inputStreamMethods.put("close", (target, name, args) -> {
            try { ((java.io.InputStream) target).close(); return null; } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        inputStreamMethods.put("skip", (target, name, args) -> {
            try { return ((java.io.InputStream) target).skip((Long) args.get(0)); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : inputStreamMethods.entrySet()) {
            registry.registerMethod(java.io.InputStream.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> outputStreamMethods = new HashMap<>();
        outputStreamMethods.put("write", (target, name, args) -> {
            java.io.OutputStream os = (java.io.OutputStream) target;
            try {
                if (args.size() == 1) {
                    Object arg = args.get(0);
                    if (arg instanceof Integer) {
                        os.write((Integer) arg);
                    } else if (arg instanceof byte[]) {
                        os.write((byte[]) arg);
                    }
                } else if (args.size() == 3 && args.get(0) instanceof byte[]) {
                    os.write((byte[]) args.get(0), (Integer) args.get(1), (Integer) args.get(2));
                }
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            return null;
        });
        outputStreamMethods.put("flush", (target, name, args) -> {
            try { ((java.io.OutputStream) target).flush(); return null; } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        outputStreamMethods.put("close", (target, name, args) -> {
            try { ((java.io.OutputStream) target).close(); return null; } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : outputStreamMethods.entrySet()) {
            registry.registerMethod(java.io.OutputStream.class, entry.getKey(), entry.getValue());
        }
    }

    private void registerNetworkClasses() {
        Map<String, NativeMethodRegistry.MethodHandler> socketMethods = new HashMap<>();

        socketMethods.put("getInputStream", (target, name, args) -> {
            try { return ((java.net.Socket) target).getInputStream(); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        socketMethods.put("getOutputStream", (target, name, args) -> {
            try { return ((java.net.Socket) target).getOutputStream(); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        socketMethods.put("close", (target, name, args) -> {
            try { ((java.net.Socket) target).close(); return null; } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        socketMethods.put("setSoTimeout", (target, name, args) -> {
            try { ((java.net.Socket) target).setSoTimeout((Integer) args.get(0)); return null; } catch (java.net.SocketException e) { throw new RuntimeException(e); }
        });
        socketMethods.put("setTcpNoDelay", (target, name, args) -> {
            try { ((java.net.Socket) target).setTcpNoDelay((Boolean) args.get(0)); return null; } catch (java.net.SocketException e) { throw new RuntimeException(e); }
        });
        socketMethods.put("isClosed", (target, name, args) -> ((java.net.Socket) target).isClosed());
        socketMethods.put("isConnected", (target, name, args) -> ((java.net.Socket) target).isConnected());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : socketMethods.entrySet()) {
            registry.registerMethod(java.net.Socket.class, entry.getKey(), entry.getValue());
        }

        Map<String, NativeMethodRegistry.MethodHandler> serverSocketMethods = new HashMap<>();

        serverSocketMethods.put("accept", (target, name, args) -> {
            try { return ((java.net.ServerSocket) target).accept(); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        serverSocketMethods.put("close", (target, name, args) -> {
            try { ((java.net.ServerSocket) target).close(); return null; } catch (java.io.IOException e) { throw new RuntimeException(e); }
        });
        serverSocketMethods.put("isClosed", (target, name, args) -> ((java.net.ServerSocket) target).isClosed());

        for (Map.Entry<String, NativeMethodRegistry.MethodHandler> entry : serverSocketMethods.entrySet()) {
            registry.registerMethod(java.net.ServerSocket.class, entry.getKey(), entry.getValue());
        }
    }


}
