package com.wanis.app.memory;

import java.util.List;

/**
 * What she remembers, behind an interface with no Android in it.
 *
 * Two rules shape it. A memory she cannot point at is not a memory, so every
 * entry carries the sentence that produced it and a time; and a memory is her
 * own data, so it survives everything except being deliberately cleared.
 */
public interface MemoryApi {

    final class Entry {
        public final String key;
        public final String value;
        public final long at;
        public final String source;

        public Entry(String key, String value, long at, String source) {
            this.key = key;
            this.value = value;
            this.at = at;
            this.source = source;
        }
    }

    /** Stores or replaces one fact. */
    void remember(String key, String value, String source);

    /** The value for a key, or null. */
    String recall(String key);

    /** Everything, newest first. */
    List<Entry> recent(int limit);

    /** Forgets one key. */
    void forget(String key);
}
