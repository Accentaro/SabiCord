package app.sabicord.plugins;

import app.sabicord.bridge.OpWalker;

import java.io.ByteArrayOutputStream;

/**
 * Removes view events from a {@code WasmRuntime.nativeDispatch} frame. A frame is one view event or a kind-04 batch of
 * them; a view event is {@code 4 zero bytes, 01 01, i32 node, u16 event, payload}.
 */
public final class DispatchFilter {
    /** Decides whether one view event is removed; may act on it. */
    public interface Drop {
        boolean test(int node, int event);
    }

    private DispatchFilter() {}

    /** The frame without the dropped events: null when nothing was dropped, empty when everything was. */
    public static byte[] filter(byte[] frame, Drop drop) {
        if (frame == null || frame.length < 12) return null;
        if (frame[0] != 4) return dropped(frame, 0, frame.length, drop) ? new byte[0] : null;
        if (frame.length < 16) return null;
        int start = 16 + OpWalker.readI32(frame, 12);
        if (start < 16 || start > frame.length) return null;
        ByteArrayOutputStream out = null;
        boolean kept = false;
        for (int at = start; at < frame.length; ) {
            if (frame.length - at < 4) return null;
            int length = OpWalker.readI32(frame, at);
            if (length < 0 || length > frame.length - at - 4) return null;
            if (dropped(frame, at + 4, length, drop)) {
                if (out == null) {
                    out = new ByteArrayOutputStream(frame.length);
                    out.write(frame, 0, at);
                }
            } else {
                if (out != null) out.write(frame, at, 4 + length);
                kept = true;
            }
            at += 4 + length;
        }
        if (out == null) return null;
        return kept ? out.toByteArray() : new byte[0];
    }

    private static boolean dropped(byte[] frame, int at, int length, Drop drop) {
        if (length < 12 || OpWalker.readI32(frame, at) != 0 || frame[at + 4] != 1 || frame[at + 5] != 1) return false;
        int node = OpWalker.readI32(frame, at + 6);
        int event = (frame[at + 10] & 0xff) | (frame[at + 11] & 0xff) << 8;
        return drop.test(node, event);
    }

    /** A kind-04 batch holding the given view events, each {@code [node, event]} with the same payload. */
    public static byte[] batch(int[][] events, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] header = new byte[16];
        header[0] = 4;
        out.write(header, 0, 16);
        for (int[] event : events) {
            int length = 12 + payload.length;
            byte[] entry = new byte[4 + length];
            putI32(entry, 0, length);
            entry[8] = 1;
            entry[9] = 1;
            putI32(entry, 10, event[0]);
            entry[14] = (byte) event[1];
            entry[15] = (byte) (event[1] >>> 8);
            System.arraycopy(payload, 0, entry, 16, payload.length);
            out.write(entry, 0, entry.length);
        }
        return out.toByteArray();
    }

    static void putI32(byte[] out, int at, int value) {
        for (int i = 0; i < 4; i++) out[at + i] = (byte) (value >>> (8 * i));
    }
}
