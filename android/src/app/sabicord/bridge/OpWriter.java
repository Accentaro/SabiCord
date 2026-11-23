package app.sabicord.bridge;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Encodes ops in the host's wire format, for nodes we own. */
public final class OpWriter {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    public OpWriter create(int id, String type, Props props) {
        out.write(1);
        i32(id);
        byte[] typeBytes = type.getBytes(StandardCharsets.UTF_8);
        u16(typeBytes.length);
        out.write(typeBytes, 0, typeBytes.length);
        props.writeTo(this);
        return this;
    }

    public OpWriter update(int id, Props props) {
        out.write(2);
        i32(id);
        props.writeTo(this);
        return this;
    }

    public OpWriter children(int parent, int[] ids) {
        out.write(3);
        i32(parent);
        i32(ids.length);
        for (int id : ids) i32(id);
        return this;
    }

    public OpWriter delete(int[] ids) {
        out.write(4);
        i32(ids.length);
        for (int id : ids) i32(id);
        return this;
    }

    public boolean isEmpty() { return out.size() == 0; }

    byte[] toByteArray() { return out.toByteArray(); }

    void u16(int value) {
        out.write(value & 0xff);
        out.write((value >>> 8) & 0xff);
    }

    void i32(int value) {
        for (int i = 0; i < 4; i++) out.write((value >>> (8 * i)) & 0xff);
    }

    void raw(byte[] bytes) { out.write(bytes, 0, bytes.length); }
}
