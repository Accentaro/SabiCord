package app.sabicord.bridge;

/**
 * Marks the signed-in user as staff in the gateway's READY and USER_UPDATE events, which is what unlocks Phoenix's
 * Dev Tools. The events reach the guest as plain JSON text inside module-event entries of {@code nativeDispatch}.
 *
 * The edit keeps the frame's length: the user's {@code flags} number is odd exactly when the staff bit (1) is set, so
 * an even number gets its last digit raised by one. Nothing is read beyond the keys looked for, nothing is stored or
 * logged, and anything unexpected leaves the frame as it was.
 */
public final class StaffFlag {
    /** Module events are entries whose first byte is 3. */
    private static final int MODULE_EVENT = 3;
    /** The gateway message starts with {@code {"t":"READY"...}}: its type is found this close to the entry's start. */
    private static final int HEADER_WINDOW = 512;

    private StaffFlag() {}

    /** Edits the frame in place; true when a staff bit was set. */
    public static boolean apply(byte[] frame) {
        try {
            if (frame == null || frame.length < 16) return false;
            if (frame[0] == MODULE_EVENT) return entry(frame, 0, frame.length);
            if (frame[0] != 4) return false;
            boolean changed = false;
            for (int at = 16 + readInt(frame, 12); at >= 16 && at + 4 <= frame.length; ) {
                int length = readInt(frame, at);
                if (length < 0 || at + 4 + length > frame.length) return changed;
                if (length > 32 && frame[at + 4] == MODULE_EVENT) changed |= entry(frame, at + 4, length);
                at += 4 + length;
            }
            return changed;
        } catch (RuntimeException error) {
            return false;
        }
    }

    private static boolean entry(byte[] f, int from, int length) {
        int end = from + length;
        int tag = indexOf(f, "\"t\":\"", from, Math.min(end, from + HEADER_WINDOW));
        if (tag < 0) return false;
        int name = tag + 5;
        boolean ready = startsWith(f, "READY\"", name, end);
        if (!ready && !startsWith(f, "USER_UPDATE\"", name, end)) return false;
        int message = lastIndexOf(f, (byte) '{', tag, from);
        if (message < 0) return false;
        int data = valueOf(f, message, end, "d");
        if (data < 0 || f[data] != '{') return false;
        int user = ready ? valueOf(f, data, end, "user") : data;
        if (user < 0 || f[user] != '{') return false;
        int flags = valueOf(f, user, end, "flags");
        if (flags < 0) return false;
        int last = flags;
        while (last < end && f[last] >= '0' && f[last] <= '9') last++;
        if (last == flags) return false;
        last--;
        int digit = f[last] - '0';
        if ((digit & 1) == 1) return false; // already odd: the staff bit is set
        f[last] = (byte) ('0' + digit + 1);
        return true;
    }

    /** The index of the value of {@code key} among the keys at the top level of the object starting at {@code object}. */
    static int valueOf(byte[] f, int object, int end, String key) {
        byte[] wanted = key.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int depth = 0;
        for (int i = object; i < end; i++) {
            byte c = f[i];
            if (c == '"') {
                int close = endOfString(f, i, end);
                if (close < 0) return -1;
                if (depth == 1 && f[close + 1 < end ? close + 1 : close] == ':' && close - i - 1 == wanted.length
                        && matches(f, i + 1, wanted)) {
                    int value = close + 2;
                    while (value < end && f[value] == ' ') value++;
                    return value < end ? value : -1;
                }
                i = close;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) return -1;
            }
        }
        return -1;
    }

    /** The index of the closing quote of the string opening at {@code open}. */
    private static int endOfString(byte[] f, int open, int end) {
        for (int i = open + 1; i < end; i++) {
            if (f[i] == '\\') i++;
            else if (f[i] == '"') return i;
        }
        return -1;
    }

    private static boolean matches(byte[] f, int at, byte[] text) {
        for (int i = 0; i < text.length; i++) if (f[at + i] != text[i]) return false;
        return true;
    }

    private static boolean startsWith(byte[] f, String text, int at, int end) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        return at + bytes.length <= end && matches(f, at, bytes);
    }

    private static int indexOf(byte[] f, String text, int from, int end) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        outer:
        for (int i = from; i + bytes.length <= end; i++) {
            for (int j = 0; j < bytes.length; j++) if (f[i + j] != bytes[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static int lastIndexOf(byte[] f, byte value, int from, int floor) {
        for (int i = from; i >= floor; i--) if (f[i] == value) return i;
        return -1;
    }

    private static int readInt(byte[] f, int at) {
        return OpWalker.readI32(f, at);
    }
}
