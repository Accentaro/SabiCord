package app.sabicord.bridge;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

/**
 * A props block as a list of (key, tag, encoded value). Used to clone a live node's props and change a few of them,
 * so our nodes keep the guest's exact styling.
 */
public final class Props {
    private static final class Entry {
        final int key;
        final int tag;
        final byte[] value;

        Entry(int key, int tag, byte[] value) {
            this.key = key;
            this.tag = tag;
            this.value = value;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    /** Adds a top-level prop copied from a batch: its value bytes are {@code [at, end)}. */
    public void copy(byte[] source, int key, int tag, int at, int end) {
        entries.add(new Entry(key, tag, Arrays.copyOfRange(source, at, end)));
    }

    public Props set(int key, NodeTree.Property property) {
        if (property == null) return put(key, 0, new byte[0]);
        return property.value == null ? this : put(key, property.tag, property.value);
    }

    public Props setBoolean(int key, boolean value) {
        return put(key, value ? 2 : 1, new byte[0]);
    }

    public Props setStringArray(int key, String value) {
        if (key < 0) return this;
        byte[] text = value.getBytes(StandardCharsets.UTF_8);
        byte[] encoded = new byte[9 + text.length];
        encoded[0] = 1;
        encoded[4] = 6;
        for (int i = 0; i < 4; i++) encoded[5 + i] = (byte) (text.length >>> (8 * i));
        System.arraycopy(text, 0, encoded, 9, text.length);
        return put(key, 7, encoded);
    }

    public void merge(Props other) {
        for (Entry entry : other.entries) put(entry.key, entry.tag, entry.value);
    }

    public Props setInteger(int key, long value, int tag) {
        byte[] encoded = new byte[tag == 4 ? 8 : 4];
        for (int i = 0; i < encoded.length; i++) encoded[i] = (byte) (value >>> (8 * i));
        return put(key, tag, encoded);
    }

    /** A true flag. */
    public Props setTrue(int key) {
        return key < 0 ? this : put(key, 2, new byte[0]);
    }

    public Props setString(int key, String value) {
        if (key < 0) return this;
        byte[] text = value.getBytes(StandardCharsets.UTF_8);
        byte[] encoded = new byte[4 + text.length];
        for (int i = 0; i < 4; i++) encoded[i] = (byte) (text.length >>> (8 * i));
        System.arraycopy(text, 0, encoded, 4, text.length);
        return put(key, 6, encoded);
    }

    public Props setDouble(int key, double value) {
        if (key < 0) return this;
        long bits = Double.doubleToLongBits(value);
        byte[] encoded = new byte[8];
        for (int i = 0; i < 8; i++) encoded[i] = (byte) (bits >>> (8 * i));
        return put(key, 5, encoded);
    }

    /** Copies one prop from {@code other} when it has it. */
    public Props copyFrom(Props other, int key) {
        for (Entry entry : other.entries) if (entry.key == key) put(key, entry.tag, entry.value);
        return this;
    }

    public boolean isEmpty() { return entries.isEmpty(); }

    /** A rect (padding, margin) as left, top, right, bottom. */
    public Props setRect(int key, float left, float top, float right, float bottom) {
        if (key < 0) return this;
        byte[] encoded = new byte[16];
        float[] values = {left, top, right, bottom};
        for (int v = 0; v < 4; v++) {
            int bits = Float.floatToIntBits(values[v]);
            for (int i = 0; i < 4; i++) encoded[4 * v + i] = (byte) (bits >>> (8 * i));
        }
        return put(key, 9, encoded);
    }

    /** A number prop's value, or null when the node has none. */
    public Double getDouble(int key) {
        for (Entry entry : entries) {
            if (entry.key != key || entry.tag != 5 || entry.value.length != 8) continue;
            long bits = 0;
            for (int i = 0; i < 8; i++) bits |= (entry.value[i] & 0xffL) << (8 * i);
            return Double.longBitsToDouble(bits);
        }
        return null;
    }

    /** Changes a prop only when the node already has it. */
    public Props replaceString(int key, String value) {
        return has(key) ? setString(key, value) : this;
    }

    public Props remove(int key) {
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) if (it.next().key == key) it.remove();
        return this;
    }

    public boolean has(int key) {
        for (Entry entry : entries) if (entry.key == key) return true;
        return false;
    }

    private Props put(int key, int tag, byte[] value) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).key == key) {
                entries.set(i, new Entry(key, tag, value));
                return this;
            }
        }
        entries.add(new Entry(key, tag, value));
        return this;
    }

    void writeTo(OpWriter out) {
        out.u16(entries.size());
        for (Entry entry : entries) {
            out.u16(entry.key);
            out.raw(new byte[] {(byte) entry.tag});
            out.raw(entry.value);
        }
    }
}
