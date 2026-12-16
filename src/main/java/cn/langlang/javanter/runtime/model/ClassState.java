package cn.langlang.javanter.runtime.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Generic views share one initialization lifecycle and one set of static fields. */
final class ClassState {
    private enum Phase { NEW, RUNNING, READY, FAILED }

    final Map<String, Object> fields = Collections.synchronizedMap(new LinkedHashMap<>());
    private volatile Phase phase = Phase.NEW;
    private Thread owner;
    private Throwable failure;

    boolean isReady() { return phase == Phase.READY; }

    void initialize(String name, Runnable initializer) {
        if (phase == Phase.READY) return;
        synchronized (this) {
            while (phase == Phase.RUNNING) {
                if (owner == Thread.currentThread()) return;
                try {
                    wait();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while initializing " + name, interrupted);
                }
            }
            if (phase == Phase.READY) return;
            if (phase == Phase.FAILED) {
                var error = new NoClassDefFoundError("Could not initialize class " + name);
                error.initCause(failure);
                throw error;
            }
            owner = Thread.currentThread();
            phase = Phase.RUNNING;
        }
        // Never hold the initialization monitor while executing script or host code.
        Throwable problem = null;
        try {
            initializer.run();
        } catch (Throwable error) {
            problem = error;
            throw error;
        } finally {
            synchronized (this) {
                owner = null;
                failure = problem;
                phase = problem == null ? Phase.READY : Phase.FAILED;
                notifyAll();
            }
        }
    }
}
