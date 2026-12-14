package cn.langlang.javanter.runtime.environment;

/** A bound assignment target. Stores return the value after conversion. */
public interface Location {
    Object get();
    Object set(Object value);
}
