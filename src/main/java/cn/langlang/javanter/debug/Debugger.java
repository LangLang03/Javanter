package cn.langlang.javanter.debug;

import cn.langlang.javanter.runtime.exception.InterpreterStackTraceElement;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/** A stop runs on the executing thread before the statement. Return the next command to resume. */
public final class Debugger {
    public enum Command { CONTINUE, STEP_INTO, STEP_OVER, STEP_OUT }
    public record Stop(String file, int line, int column, Map<String,Object> locals,
                       List<InterpreterStackTraceElement> stack) {}
    private record Location(String file, int line) {}
    private final Set<Location> points = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean pause = new AtomicBoolean();
    private final ThreadLocal<Integer> nextDepth = new ThreadLocal<>();
    private final Function<Stop,Command> handler;

    public Debugger(Function<Stop,Command> handler) { this.handler = Objects.requireNonNull(handler); }
    public Debugger breakpoint(String file, int line) {
        if (line < 1) throw new IllegalArgumentException("Lines start at 1");
        points.add(new Location(Objects.requireNonNull(file), line));
        return this;
    }
    public void remove(String file, int line) { points.remove(new Location(file, line)); }
    public void pause() { pause.set(true); }
    public void finished() { nextDepth.remove(); }

    public void statement(String file, int line, int column, int depth, Supplier<Map<String,Object>> locals,
                          Supplier<List<InterpreterStackTraceElement>> stack) {
        Integer step = nextDepth.get();
        if (!pause.getAndSet(false) && (step == null || depth > step)
                && (points.isEmpty() || !points.contains(new Location(file,line)))) return;
        nextDepth.remove();
        Stop stop = new Stop(file, line, column, Collections.unmodifiableMap(locals.get()),
                Collections.unmodifiableList(stack.get()));
        switch (handler.apply(stop)) {
            case STEP_INTO -> nextDepth.set(Integer.MAX_VALUE);
            case STEP_OVER -> nextDepth.set(depth);
            case STEP_OUT -> nextDepth.set(depth - 1);
            case CONTINUE -> { }
        }
    }
}
