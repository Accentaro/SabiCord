package app.sabicord.bridge;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * One UI op batch on its way to the host. Values are edited in place at the same width; new ops are appended after
 * the guest's last op. The guest's buffer holds more than {@code length} bytes and the host reads past the ops, so
 * every copy keeps the whole buffer.
 */
public final class Batch {
    final byte[] in;
    final int length;
    private byte[] edited;
    private final ByteArrayOutputStream appended = new ByteArrayOutputStream();
    private final List<Replacement> replacements = new ArrayList<>();
    private int sizeChange;

    private static final class Replacement {
        final int start, end;
        final byte[] bytes;

        Replacement(int start, int end, byte[] bytes) {
            this.start = start;
            this.end = end;
            this.bytes = bytes;
        }
    }

    public Batch(byte[] in, int length) {
        this.in = in;
        this.length = length;
    }

    public byte[] bytes() { return edited != null ? edited : in; }

    public void put32(int at, int value) {
        byte[] out = copy();
        for (int i = 0; i < 4; i++) out[at + i] = (byte) (value >>> (8 * i));
    }

    public void put64(int at, long value) {
        byte[] out = copy();
        for (int i = 0; i < 8; i++) out[at + i] = (byte) (value >>> (8 * i));
    }

    /** Adds ops that run after the guest's ops in this batch. */
    public void append(OpWriter ops) {
        byte[] encoded = ops.toByteArray();
        appended.write(encoded, 0, encoded.length);
    }

    public void replace(int start, int end, OpWriter ops) {
        byte[] encoded = ops.toByteArray();
        replacements.add(new Replacement(start, end, encoded));
        sizeChange += encoded.length - (end - start);
    }

    public boolean changed() { return edited != null || appended.size() > 0 || !replacements.isEmpty(); }

    /** The buffer to hand to the host. */
    public byte[] result() {
        if (appended.size() == 0 && replacements.isEmpty()) return bytes();
        byte[] source = bytes(), ops = appended.toByteArray();
        byte[] out = new byte[source.length + ops.length + sizeChange];
        int read = 0, write = 0;
        for (Replacement replacement : replacements) {
            int gap = replacement.start - read;
            System.arraycopy(source, read, out, write, gap);
            write += gap;
            System.arraycopy(replacement.bytes, 0, out, write, replacement.bytes.length);
            write += replacement.bytes.length;
            read = replacement.end;
        }
        System.arraycopy(source, read, out, write, length - read);
        System.arraycopy(ops, 0, out, length + sizeChange, ops.length);
        System.arraycopy(source, length, out, resultLength(), source.length - length);
        return out;
    }

    public int resultLength() { return length + sizeChange + appended.size(); }

    private byte[] copy() {
        if (edited == null) edited = in.clone();
        return edited;
    }
}
