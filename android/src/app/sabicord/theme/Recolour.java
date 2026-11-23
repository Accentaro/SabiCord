package app.sabicord.theme;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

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

    private final Map<Integer, String> roles = new HashMap<>();
    private final Set<Integer> notColour = new HashSet<>();
    private final Diagnostics diagnostics;
    private volatile CompiledTheme theme = CompiledTheme.NONE;

    public Recolour(PropTable props, Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
        for (String[] entry : ROLE_PROPS) {
            int id = props.id(entry[0]);
            if (id >= 0) roles.put(id, entry[1]);
        }
        for (String name : NOT_COLOUR) {
            int id = props.id(name);
            if (id >= 0) notColour.add(id);
        }
    }

    public void setTheme(CompiledTheme theme) { this.theme = theme; }

    public CompiledTheme theme() { return theme; }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        CompiledTheme current = theme;
        if (current.isEmpty()) return;
        byte[] bytes = batch.bytes();
        String role = roles.get(prop);
        switch (tag) {
            case 4: {
                long value = OpWalker.readI64(bytes, at);
                if ((value >>> 32) != 0 || notColour.contains(prop)) return;
                Long to = current.map(role, value);
                if (to != null) batch.put64(at, to);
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

    /** A colour from a source that is not a prop (chat rows), by role name. */
    public Long mapRole(String role, long argb) {
        CompiledTheme current = theme;
        return current.isEmpty() ? null : current.map(role, argb);
    }
}
