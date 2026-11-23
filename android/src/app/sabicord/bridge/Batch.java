package app.sabicord.bridge;

import java.io.ByteArrayOutputStream;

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

    public boolean changed() { return edited != null || appended.size() > 0; }

    /** The buffer to hand to the host. */
    public byte[] result() {
        if (appended.size() == 0) return bytes();
        byte[] source = bytes(), ops = appended.toByteArray();
        byte[] out = new byte[source.length + ops.length];
        System.arraycopy(source, 0, out, 0, length);
        System.arraycopy(ops, 0, out, length, ops.length);
        System.arraycopy(source, length, out, length + ops.length, source.length - length);
        return out;
    }

    public int resultLength() { return length + appended.size(); }

    private byte[] copy() {
        if (edited == null) edited = in.clone();
        return edited;
    }
}
