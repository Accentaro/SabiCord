package app.sabicord.bridge;

import java.nio.charset.StandardCharsets;

/**
 * Reads a UI op batch and reports it to visitors. Layout: {@code u8 version}, then ops (1 create, 2 update, 3 children,
 * 4 delete, 5 root, 6 focus, 7 scrollTo, 8 requestFrame, 9 motion, 10 childEdits) with tagged prop values. Every read is bounds-checked
 * against the op length; on anything unknown the walk stops and reports why, and the caller passes the rest through.
 */
public final class OpWalker {
    /** Why a walk stopped early, for diagnostics: "~op<N>@<offset>/<len>" or "~exc <message>@<offset>/<len>". */
    public String stopped;

    private final Batch batch;
    private final byte[] in;
    private final int length;
    private final OpVisitor[] visitors;
    private int position;
    private boolean portable;
    /** The last ops read, as "op@offset", for diagnostics. */
    private final java.util.ArrayDeque<String> recent = new java.util.ArrayDeque<>();

    private OpWalker(Batch batch, OpVisitor[] visitors) {
        this.batch = batch;
        this.in = batch.bytes();
        this.length = batch.length;
        this.visitors = visitors;
    }

    /** Walks the batch. Returns null when every op was read, else the reason it stopped. */
    public static String walk(Batch batch, OpVisitor... visitors) {
        OpWalker walker = new OpWalker(batch, visitors);
        try {
            if (!walker.run()) return walker.stopped;
        } catch (RuntimeException e) {
            return "~exc " + e.getClass().getSimpleName() + " " + e.getMessage() + "@" + walker.position + "/" + walker.length
                    + " after " + walker.recent;
        }
        for (OpVisitor visitor : visitors) visitor.end(batch);
        return null;
    }

    private boolean run() {
        need(1);
        position++; // batch version
        while (position < length) {
            int opAt = position;
            int op = u8();
            if (recent.size() == 6) recent.removeFirst();
            recent.addLast(op + "@" + opAt);
            switch (op) {
                case 1: {
                    int id = i32();
                    int typeLength = u16();
                    need(typeLength);
                    String type = new String(in, position, typeLength, StandardCharsets.UTF_8);
                    position += typeLength;
                    for (OpVisitor visitor : visitors) visitor.create(id, type, position);
                    props(id);
                    break;
                }
                case 2: {
                    int id = i32();
                    for (OpVisitor visitor : visitors) visitor.update(id);
                    props(id);
                    break;
                }
                case 3: {
                    int parent = i32();
                    int[] ids = ids(i32());
                    for (OpVisitor visitor : visitors) visitor.children(parent, ids);
                    break;
                }
                case 4: {
                    int[] ids = ids(i32());
                    for (OpVisitor visitor : visitors) visitor.deleted(ids);
                    break;
                }
                case 5: {
                    int id = i32();
                    for (OpVisitor visitor : visitors) visitor.root(id);
                    break;
                }
                case 6: if (u8() != 0) position += need(4); break;
                case 7: position += need(4); skip(u8()); break;
                case 8: break;
                case 9: {
                    int start = position + 4;
                    skipWords();
                    for (OpVisitor visitor : visitors) visitor.motion(batch, start, position);
                    break;
                }
                case 10: {
                    int parent = i32(), edits = count(i32());
                    for (OpVisitor visitor : visitors) visitor.childEditsStart(parent, opAt);
                    for (int i = 0; i < edits; i++) {
                        int keep = count(i32()), delete = count(i32());
                        int[] ids = ids(i32());
                        for (OpVisitor visitor : visitors) {
                            visitor.inserted(parent, ids);
                            visitor.childEdit(parent, keep, delete, ids);
                        }
                    }
                    for (OpVisitor visitor : visitors) visitor.childEditsEnd(batch, parent, opAt, position);
                    break;
                }
                default:
                    stopped = "~op" + op + "@" + opAt + "/" + length + " after " + recent;
                    return false;
            }
        }
        return true;
    }

    private void props(int node) {
        int count = u16();
        for (int i = 0; i < count; i++) {
            int key = u16();
            int tag = u8(), at = position;
            portable = true;
            value(node, key, tag, true);
            for (OpVisitor visitor : visitors) visitor.valueEnd(batch, node, key, tag, at, position, portable);
        }
        for (OpVisitor visitor : visitors) visitor.propsEnd(node, position);
    }

    private void value(int node, int prop, int tag, boolean topLevel) {
        int at = position;
        for (OpVisitor visitor : visitors) visitor.value(batch, node, prop, tag, at, topLevel);
        switch (tag) {
            case 7: {
                int n = count(i32());
                for (int i = 0; i < n; i++) value(node, prop, u8(), false);
                return;
            }
            case 8: {
                int n = count(i32());
                for (int i = 0; i < n; i++) {
                    int key = u16();
                    value(node, key, u8(), false);
                }
                return;
            }
            default:
                skip(tag);
        }
    }

    private void skip(int tag) {
        switch (tag) {
            case 0: case 1: case 2: return;
            case 3: position += need(4); return;
            case 4: case 5: position += need(8); return;
            case 6: { int n = count(i32()); position += need(n); return; }
            case 7: { int n = count(i32()); for (int i = 0; i < n; i++) skip(u8()); return; }
            case 8: { int n = count(i32()); for (int i = 0; i < n; i++) { position += need(2); skip(u8()); } return; }
            case 9: position += need(16); return;
            case 10: {
                int n = count(i32());
                for (int i = 0; i < n; i++) { int keyLength = count(i32()); position += need(keyLength); skip(u8()); }
                return;
            }
            case 11: portable = false; skipWords(); return;
            case 12: { portable = false; position += need(4); int n = u16(); position += need(6L * n); return; }
            default: throw new IllegalStateException("tag " + tag);
        }
    }

    /** An i32 count then that many i32s. The count is read first: {@code position += ...i32()} would not see it advance. */
    private void skipWords() {
        int n = count(i32());
        position += need(4L * n);
    }

    // ---- reads ----------------------------------------------------------------------------------------------------

    private int need(long bytes) {
        if (bytes < 0 || position + bytes > length) throw new IndexOutOfBoundsException("past op length");
        return (int) bytes;
    }

    private int count(int n) {
        if (n < 0) throw new IllegalStateException("negative count");
        return n;
    }

    private int u8() { need(1); return in[position++] & 0xff; }

    private int u16() {
        need(2);
        int value = (in[position] & 0xff) | (in[position + 1] & 0xff) << 8;
        position += 2;
        return value;
    }

    private int i32() {
        need(4);
        int value = readI32(in, position);
        position += 4;
        return value;
    }

    private int[] ids(int n) {
        need(4L * count(n));
        int[] ids = new int[n];
        for (int i = 0; i < n; i++) ids[i] = i32();
        return ids;
    }

    // ---- value readers for visitors -------------------------------------------------------------------------------

    public static int readI32(byte[] in, int at) {
        return (in[at] & 0xff) | (in[at + 1] & 0xff) << 8 | (in[at + 2] & 0xff) << 16 | (in[at + 3] & 0xff) << 24;
    }

    public static long readI64(byte[] in, int at) {
        return (readI32(in, at) & 0xffffffffL) | ((long) readI32(in, at + 4) << 32);
    }

    /** A tag-6 string value at {@code at}. */
    public static String readString(byte[] in, int at) {
        return new String(in, at + 4, readI32(in, at), StandardCharsets.UTF_8);
    }

    /**
     * True when the string at {@code at} (a length, then its bytes) contains {@code needle}. Most strings in a batch are
     * not the ones a visitor wants, and this tells without making a String of each.
     */
    public static boolean stringContains(byte[] in, int at, byte[] needle) {
        int length = readI32(in, at), start = at + 4;
        if (length < needle.length || start + length > in.length) return false;
        outer:
        for (int i = start; i + needle.length <= start + length; i++) {
            for (int j = 0; j < needle.length; j++) if (in[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }

    /** True when the string at {@code at} starts with {@code prefix}. */
    public static boolean stringStartsWith(byte[] in, int at, byte[] prefix) {
        int length = readI32(in, at), start = at + 4;
        if (length < prefix.length || start + length > in.length) return false;
        for (int j = 0; j < prefix.length; j++) if (in[start + j] != prefix[j]) return false;
        return true;
    }
}
