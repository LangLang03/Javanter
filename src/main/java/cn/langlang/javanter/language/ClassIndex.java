package cn.langlang.javanter.language;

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
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, List<Entry>> children = new HashMap<>();
    private final Set<String> packages = new TreeSet<>();
    public static final ClassIndex EMPTY = new ClassIndex(Collections.emptyMap());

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
