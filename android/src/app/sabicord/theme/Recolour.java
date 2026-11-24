package app.sabicord.theme;


import app.sabicord.Diagnostics;
import app.sabicord.bridge.Batch;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.PropTable;

/**
 * Recolours a batch in place with the active theme. Colours are i64 for opaque values and i32 for translucent ones;
 * i32 values are only treated as colours on props whose name says they are. Integer arrays (style and motion data)
 * change only on exact table matches.
 */
public final class Recolour implements OpVisitor {
    /** Which role a prop's colours play. Others use the role-less table. Seen on 356.7. */
    private static final String[][] ROLE_PROPS = {
            {"background", "bg"}, {"color", "fg"}, {"tint", "fg"}, {"worklet", "bg"}, {"viewMotion", "bg"},
    };
    /** Props whose i64 values are motion data, not colours. */
    private static final String[] NOT_COLOUR = {"panWorklet", "portalSlot"};

    /** The role of each prop id that has one, and which props hold motion data: arrays, as they are asked per value. */
    private final String[] roleOf;
    private final boolean[] notColour;
    private final Diagnostics diagnostics;
    private volatile CompiledTheme theme = CompiledTheme.NONE;

    public Recolour(PropTable props, Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
        roleOf = new String[props.size()];
        notColour = new boolean[props.size()];
        for (String[] entry : ROLE_PROPS) {
            int id = props.id(entry[0]);
            if (id >= 0) roleOf[id] = entry[1];
        }
        for (String name : NOT_COLOUR) {
            int id = props.id(name);
            if (id >= 0) notColour[id] = true;
        }
    }

    public void setTheme(CompiledTheme theme) { this.theme = theme; }

    public CompiledTheme theme() { return theme; }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        CompiledTheme current = theme;
        if (current.isEmpty()) return;
        byte[] bytes = batch.bytes();
        String role = prop >= 0 && prop < roleOf.length ? roleOf[prop] : null;
        switch (tag) {
            case 4: {
                long value = OpWalker.readI64(bytes, at);
                if ((value >>> 32) != 0 || (prop >= 0 && prop < notColour.length && notColour[prop])) return;
                Long to = current.map(role, value);
                if (to != null) batch.put64(at, "bg".equals(role) ? solid(current, to) : to);
                else diagnostics.unmapped(prop, value);
                return;
            }
            case 3: {
                if (role == null || !topLevel) return;
                long value = OpWalker.readI32(bytes, at) & 0xffffffffL;
                Long to = current.map(role, value);
                if (to != null) batch.put32(at, (int) (long) to);
                return;
            }
            case 11: {
                int count = OpWalker.readI32(bytes, at);
                for (int i = 0; i < count; i++) {
                    int position = at + 4 + 4 * i;
                    long value = OpWalker.readI32(bytes, position) & 0xffffffffL;
                    Long to = current.exact(role, value);
                    if (to != null) batch.put32(position, (int) (long) to);
                }
                return;
            }
            default:
        }
    }

    /**
     * A background the guest drew opaque stays opaque. Themes may give surfaces some transparency to show artwork
     * through them (Valenced draws them over its artwork), but Phoenix stacks sheets, menus and the chat box over other
     * content, which would show through. So a translucent theme colour is laid over the theme's base colour.
     */
    private static long solid(CompiledTheme theme, long colour) {
        long alpha = (colour >>> 24) & 0xff;
        if (alpha == 0xff) return colour;
        long floor = theme.token("BACKGROUND_BASE_LOWEST", 0xff000000) & 0xffffffffL;
        long out = 0xffL << 24;
        for (int shift = 0; shift <= 16; shift += 8) {
            long over = (colour >> shift) & 0xff, under = (floor >> shift) & 0xff;
            out |= ((over * alpha + under * (255 - alpha) + 127) / 255) << shift;
        }
        return out;
    }

    /** A colour from a source that is not a prop (chat rows), by role name. */
    public Long mapRole(String role, long argb) {
        CompiledTheme current = theme;
        return current.isEmpty() ? null : current.map(role, argb);
    }
}
