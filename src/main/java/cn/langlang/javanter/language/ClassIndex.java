package cn.langlang.javanter.language;

import cn.langlang.javanter.runtime.ClassLoading;
import java.io.*;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

/** Immutable after publication. Only names and flags are resident, never live Class objects. */
public final class ClassIndex {
    public record Entry(String name, String simple, int flags) {
        Entry(String name, int flags) {
            this(name, name.substring(Math.max(name.lastIndexOf('.'), name.lastIndexOf('$')) + 1), flags);
        }
        boolean visible() {
            return Modifier.isPublic(flags) && (flags & 0x1000) == 0 && !simple.isEmpty()
                    && Character.isJavaIdentifierStart(simple.charAt(0)) && !name.contains("$$");
        }
        public boolean annotation() { return (flags & 0x2000) != 0; }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, List<Entry>> children = new HashMap<>();
    private final Set<String> packages = new TreeSet<>();
    public static final ClassIndex EMPTY = new ClassIndex(Collections.emptyMap());
    /** Common JDK types available without scanning a class path; built lazily and reused. */
    private static final class Standard {
        static final ClassIndex INSTANCE = build();
        private static ClassIndex build() {
            var types = new LinkedHashMap<String, Integer>();
            for (var name : NAMES) {
                var type = ClassLoading.loadClassOrNull(name);
                if (type != null) types.put(name, type.getModifiers());
            }
            return new ClassIndex(types);
        }
    }
    /** Adds classes from a host class loader or build step, keeping the index Android friendly. */
    public static final class Builder {
        private final Map<String, Integer> types = new LinkedHashMap<>();
        public Builder add(Class<?> type) {
            return add(type.getName().replace('$', '.'), type.getModifiers());
        }
        public Builder add(String name) { return add(name, Modifier.PUBLIC); }
        public Builder add(String name, int flags) {
            types.put(name.replace('$', '.'), flags);
            return this;
        }
        public Builder addAll(Collection<Class<?>> types) {
            for (var type : types) add(type);
            return this;
        }
        public ClassIndex build() { return new ClassIndex(types); }
    }

    public static Builder builder() { return new Builder(); }
    /** The fixed catalog of JDK types used when no project class index is supplied. */
    public static ClassIndex standard() { return Standard.INSTANCE; }

    // Probe-friendly subset of the JDK the interpreter already resolves by simple name.
    // Keep entries loadable on every supported VM; missing classes are skipped.
    private static final List<String> NAMES = List.of(
            "java.lang.Object", "java.lang.String", "java.lang.StringBuilder", "java.lang.StringBuffer",
            "java.lang.CharSequence", "java.lang.Number", "java.lang.Integer", "java.lang.Long",
            "java.lang.Double", "java.lang.Float", "java.lang.Short", "java.lang.Byte",
            "java.lang.Character", "java.lang.Boolean", "java.lang.Math", "java.lang.StrictMath",
            "java.lang.System", "java.lang.Thread", "java.lang.ThreadLocal", "java.lang.Runnable",
            "java.lang.Throwable", "java.lang.Exception", "java.lang.RuntimeException", "java.lang.Error",
            "java.lang.IllegalArgumentException", "java.lang.IllegalStateException", "java.lang.NullPointerException",
            "java.lang.ClassCastException", "java.lang.IndexOutOfBoundsException", "java.lang.UnsupportedOperationException",
            "java.lang.NumberFormatException", "java.lang.InterruptedException", "java.lang.AutoCloseable",
            "java.lang.Comparable", "java.lang.Iterable", "java.lang.Class", "java.lang.Enum", "java.lang.Record",
            "java.lang.Void", "java.lang.Deprecated", "java.lang.Override", "java.lang.SuppressWarnings",
            "java.lang.FunctionalInterface", "java.lang.SafeVarargs", "java.lang.Process",
            "java.util.List", "java.util.ArrayList", "java.util.LinkedList", "java.util.Set", "java.util.HashSet",
            "java.util.LinkedHashSet", "java.util.TreeSet", "java.util.SortedSet", "java.util.NavigableSet",
            "java.util.Map", "java.util.HashMap", "java.util.LinkedHashMap", "java.util.TreeMap",
            "java.util.SortedMap", "java.util.NavigableMap", "java.util.Collection", "java.util.Collections",
            "java.util.Arrays", "java.util.Objects", "java.util.Optional", "java.util.OptionalInt",
            "java.util.OptionalLong", "java.util.OptionalDouble", "java.util.Iterator", "java.util.ListIterator",
            "java.util.Scanner", "java.util.Random", "java.util.Date", "java.util.Calendar",
            "java.util.GregorianCalendar", "java.util.UUID", "java.util.Deque", "java.util.ArrayDeque",
            "java.util.Queue", "java.util.PriorityQueue", "java.util.Comparator", "java.util.Spliterator",
            "java.util.BitSet", "java.util.Locale", "java.util.Currency", "java.util.Timer",
            "java.util.TimerTask", "java.util.StringJoiner", "java.util.Formatter",
            "java.util.function.Function", "java.util.function.BiFunction", "java.util.function.Supplier",
            "java.util.function.Consumer", "java.util.function.BiConsumer", "java.util.function.Predicate",
            "java.util.function.BiPredicate", "java.util.function.UnaryOperator", "java.util.function.BinaryOperator",
            "java.util.stream.Stream", "java.util.stream.IntStream", "java.util.stream.LongStream",
            "java.util.stream.DoubleStream", "java.util.stream.Collectors",
            "java.util.concurrent.ConcurrentHashMap", "java.util.concurrent.ConcurrentMap",
            "java.util.concurrent.ConcurrentLinkedQueue", "java.util.concurrent.CopyOnWriteArrayList",
            "java.util.concurrent.ExecutorService", "java.util.concurrent.Executors", "java.util.concurrent.Executor",
            "java.util.concurrent.Future", "java.util.concurrent.CompletableFuture", "java.util.concurrent.TimeUnit",
            "java.util.concurrent.CountDownLatch", "java.util.concurrent.Semaphore",
            "java.util.concurrent.BlockingQueue", "java.util.concurrent.LinkedBlockingQueue",
            "java.util.concurrent.ArrayBlockingQueue", "java.util.concurrent.ThreadPoolExecutor",
            "java.util.concurrent.ScheduledExecutorService", "java.util.concurrent.atomic.AtomicInteger",
            "java.util.concurrent.atomic.AtomicLong", "java.util.concurrent.atomic.AtomicBoolean",
            "java.util.concurrent.atomic.AtomicReference", "java.util.regex.Pattern", "java.util.regex.Matcher",
            "java.util.regex.MatchResult",
            "java.io.File", "java.io.InputStream", "java.io.OutputStream", "java.io.Reader", "java.io.Writer",
            "java.io.BufferedReader", "java.io.BufferedWriter", "java.io.FileReader", "java.io.FileWriter",
            "java.io.PrintWriter", "java.io.PrintStream", "java.io.StringReader", "java.io.StringWriter",
            "java.io.ByteArrayInputStream", "java.io.ByteArrayOutputStream", "java.io.IOException",
            "java.io.FileNotFoundException", "java.io.UncheckedIOException", "java.io.EOFException",
            "java.io.Serializable", "java.io.Closeable", "java.io.Flushable", "java.io.Console",
            "java.io.RandomAccessFile",
            "java.nio.ByteBuffer", "java.nio.CharBuffer", "java.nio.ShortBuffer", "java.nio.IntBuffer",
            "java.nio.LongBuffer", "java.nio.FloatBuffer", "java.nio.DoubleBuffer", "java.nio.Buffer",
            "java.nio.charset.StandardCharsets", "java.nio.charset.Charset", "java.nio.file.Path",
            "java.nio.file.Paths", "java.nio.file.Files", "java.nio.file.StandardOpenOption",
            "java.math.BigDecimal", "java.math.BigInteger", "java.math.MathContext", "java.math.RoundingMode",
            "java.time.LocalDate", "java.time.LocalTime", "java.time.LocalDateTime", "java.time.Instant",
            "java.time.Duration", "java.time.Period", "java.time.ZonedDateTime", "java.time.ZoneId",
            "java.time.ZoneOffset", "java.time.DayOfWeek", "java.time.Month", "java.time.Year",
            "java.time.YearMonth", "java.time.temporal.ChronoUnit", "java.time.Clock",
            "java.time.format.DateTimeFormatter", "java.text.SimpleDateFormat", "java.text.DateFormat",
            "java.text.DecimalFormat", "java.text.NumberFormat", "java.text.MessageFormat", "java.text.Format",
            "java.text.ParseException", "java.text.Collator", "java.net.URI", "java.net.URL",
            "java.net.URLEncoder", "java.net.URLDecoder", "java.net.InetAddress", "java.net.Socket",
            "java.net.ServerSocket", "java.net.HttpURLConnection", "java.net.UnknownHostException",
            "java.lang.reflect.Method", "java.lang.reflect.Field", "java.lang.reflect.Constructor",
            "java.lang.reflect.Modifier", "java.lang.reflect.Array", "java.lang.reflect.Proxy",
            "java.lang.reflect.Parameter", "java.util.logging.Logger", "java.util.logging.Level");


    public ClassIndex(Map<String,Integer> types) {
        types.forEach((name, flags) -> entries.add(new Entry(name, flags)));
        entries.sort(Comparator.comparing(Entry::simple,String.CASE_INSENSITIVE_ORDER).thenComparing(Entry::name));
        for (Entry e : entries) {
            if (!e.visible() || e.name.contains("$")) continue;
            String pkg = owner(e.name);
            children.computeIfAbsent(pkg, ignored -> new ArrayList<>()).add(e);
            while (!pkg.isEmpty() && packages.add(pkg)) pkg = owner(pkg);
        }
    }
    static String owner(String name) { return name.substring(0,Math.max(0,name.lastIndexOf('.'))); }
    public int size() { return entries.size(); }
    public List<Entry> inPackage(String name) { return Collections.unmodifiableList(children.getOrDefault(name,Collections.emptyList())); }
    void packages(String parent, Consumer<String> accept) {
        for (String pkg : packages) {
            int dot = pkg.lastIndexOf('.');
            if (dot < 0 ? parent.isEmpty() : dot == parent.length() && pkg.startsWith(parent))
                accept.accept(pkg.substring(dot + 1));
        }
    }
    void matching(String prefix, Consumer<Entry> accept) {
        int low = 0, high = entries.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (entries.get(mid).simple.compareToIgnoreCase(prefix) < 0) low = mid + 1;
            else high = mid;
        }
        for (int i = low; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (!entry.simple.regionMatches(true,0,prefix,0,prefix.length())) break;
            if (entry.visible()) accept.accept(entry);
        }
    }

    public void write(OutputStream stream, String stamp) throws IOException {
        var checked = new CheckedOutputStream(new BufferedOutputStream(stream),new CRC32());
        var out = new DataOutputStream(checked);
        out.writeUTF(stamp);
        out.writeInt(entries.size());
        for (Entry e : entries) { out.writeUTF(e.name); out.writeInt(e.flags); }
        out.writeLong(checked.getChecksum().getValue());
        out.flush();
    }
    public static ClassIndex read(InputStream stream, String stamp) throws IOException {
        var checked = new CheckedInputStream(new BufferedInputStream(stream),new CRC32());
        var in = new DataInputStream(checked);
        if (!stamp.equals(in.readUTF())) throw new IOException("Classpath changed");
        int count = in.readInt();
        if (count <= 0 || count > 1000000) throw new IOException("Invalid index size");
        var types = new HashMap<String,Integer>();
        for (int i = 0; i < count; i++) types.put(in.readUTF(),in.readInt());
        if (checked.getChecksum().getValue() != in.readLong() || in.read() != -1)
            throw new IOException("Invalid index checksum");
        return new ClassIndex(types);
    }
}
