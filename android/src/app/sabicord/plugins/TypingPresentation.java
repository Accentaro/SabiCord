package app.sabicord.plugins;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import app.sabicord.bridge.OpWalker;

final class TypingPresentation {
    private static final byte[] EVENT = ascii("\"t\":\"TYPING_START\"");
    private static final byte[] TYPE = ascii("\"t\"");
    private static final byte[] DISPATCH = ascii("\"TYPING_START\"");
    private static final byte[] OPCODE = ascii("\"op\"");
    private static final byte[] DATA = ascii("\"d\"");
    private static final byte[] STYLE = ascii("\"typing_indicator_style\"");
    private static final byte[] NULL = ascii("null");

    private TypingPresentation() {}

    static byte[] rewrite(byte[] frame) {
        if (frame == null || frame.length < 16) return null;
        if (frame[0] == 3) return strip(frame, 0, frame.length, null);
        if (frame[0] != 4) return null;
        int header = OpWalker.readI32(frame, 12);
        if (header < 0 || header > frame.length - 16) return null;
        byte[] result = null;
        for (int at = 16 + header; at <= frame.length - 4; ) {
            int length = OpWalker.readI32(frame, at);
            at += 4;
            if (length < 0 || length > frame.length - at) return null;
            if (length >= 16 && frame[at] == 3) result = strip(frame, at, at + length, result);
            at += length;
        }
        return result;
    }

    private static byte[] strip(byte[] frame, int from, int limit, byte[] result) {
        int event = indexOf(frame, EVENT, from + 16, Math.min(limit, from + 528));
        if (event < 0 || indexOf(frame, STYLE, from + 16, limit) < 0) return result;
        int start = from + 16;
        while (start < event && frame[start] != '{') start++;
        if (start == event) return result;
        int type = field(frame, start, limit, TYPE);
        int opcode = field(frame, start, limit, OPCODE);
        if (type < 0 || !matches(frame, DISPATCH, type, limit) || opcode < 0 || frame[opcode] != '0') return result;
        int data = field(frame, start, limit, DATA);
        if (data < 0 || frame[data] != '{') return result;
        int style = field(frame, data, limit, STYLE);
        if (style < 0 || frame[style] != '{') return result;
        int end = objectEnd(frame, style, limit);
        if (end < style + NULL.length) return result;
        // Keep the event header and every following batch entry at the same offsets.
        if (result == null) result = frame.clone();
        System.arraycopy(NULL, 0, result, style, NULL.length);
        Arrays.fill(result, style + NULL.length, end, (byte) ' ');
        return result;
    }

    private static int field(byte[] bytes, int start, int limit, byte[] key) {
        int depth = 1;
        for (int at = start + 1; at < limit && depth > 0; at++) {
            byte current = bytes[at];
            if (current == '"') {
                int end = stringEnd(bytes, at, limit);
                if (end < 0) return -1;
                if (depth == 1 && end - at == key.length && matches(bytes, key, at, end)) {
                    int colon = skipSpace(bytes, end, limit);
                    if (colon < limit && bytes[colon] == ':') {
                        int value = skipSpace(bytes, colon + 1, limit);
                        return value < limit ? value : -1;
                    }
                }
                at = end - 1;
            } else if (current == '{' || current == '[') depth++;
            else if (current == '}' || current == ']') depth--;
        }
        return -1;
    }

    private static int objectEnd(byte[] bytes, int start, int limit) {
        int depth = 1;
        for (int at = start + 1; at < limit; at++) {
            if (bytes[at] == '"') {
                int end = stringEnd(bytes, at, limit);
                if (end < 0) return -1;
                at = end - 1;
            } else if (bytes[at] == '{') depth++;
            else if (bytes[at] == '}' && --depth == 0) return at + 1;
        }
        return -1;
    }

    private static int stringEnd(byte[] bytes, int start, int limit) {
        for (int at = start + 1; at < limit; at++) {
            if (bytes[at] == '\\') at++;
            else if (bytes[at] == '"') return at + 1;
        }
        return -1;
    }

    private static int skipSpace(byte[] bytes, int at, int limit) {
        while (at < limit && (bytes[at] == ' ' || bytes[at] == '\t' || bytes[at] == '\n' || bytes[at] == '\r')) at++;
        return at;
    }

    private static int indexOf(byte[] bytes, byte[] key, int from, int limit) {
        for (int at = from; at <= limit - key.length; at++) if (matches(bytes, key, at, limit)) return at;
        return -1;
    }

    private static boolean matches(byte[] bytes, byte[] key, int at, int limit) {
        if (at > limit - key.length) return false;
        for (byte part : key) if (bytes[at++] != part) return false;
        return true;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }
}
