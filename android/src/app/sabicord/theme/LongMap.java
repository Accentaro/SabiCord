package app.sabicord.theme;

import java.util.Map;

/**
 * A read-only map from colours to colours, with no boxing. Recolour asks it about every colour and every word of every
 * style array in a batch, so a lookup must not allocate. Colours are unsigned 32-bit values, so -1 is free to mean
 * "not there".
 */
final class LongMap {
    static final long ABSENT = -1;

    private final long[] keys;
    private final long[] values;
    private final boolean[] used;
    private final int mask;
    private final int size;

    LongMap(Map<Long, Long> source) {
        size = source.size();
        int capacity = Integer.highestOneBit(Math.max(2, size * 2 - 1)) << 1;
        keys = new long[capacity];
        values = new long[capacity];
        used = new boolean[capacity];
        mask = capacity - 1;
        for (Map.Entry<Long, Long> entry : source.entrySet()) {
            int slot = slot(entry.getKey());
            while (used[slot]) slot = (slot + 1) & mask;
            used[slot] = true;
            keys[slot] = entry.getKey();
            values[slot] = entry.getValue();
        }
    }

    boolean isEmpty() { return size == 0; }

    long get(long key) {
        for (int slot = slot(key); used[slot]; slot = (slot + 1) & mask) if (keys[slot] == key) return values[slot];
        return ABSENT;
    }

    private int slot(long key) {
        int hash = (int) (key ^ (key >>> 32)) * 0x9e3779b1;
        return (hash ^ (hash >>> 15)) & mask;
    }
}
