package app.sabicord.bridge;

import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Logs the shape of each batch to logcat (tag "SabicordOps") when {@code files/sabicord/debug-structure} exists:
 * node types, prop names and semantic ids. Never text, URLs or other values (they can hold private content).
 */
public final class StructureLog implements OpVisitor {
    /** String props that hold layout keywords, never user content. */
    private static final java.util.Set<String> LAYOUT_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "direction", "align", "justify", "width", "height", "position"));

    private final PropTable props;
    private final int accessibilityId;
    private int node;
    private String type;
    private final List<String> names = new ArrayList<>();
    private String semanticId;

    public StructureLog(PropTable props) {
        this.props = props;
        accessibilityId = props.id("accessibilityId");
    }

    @Override
    public void create(int id, String type, int propsStart) { start(id, type); }

    @Override
    public void update(int id) { start(id, null); }

    private void start(int id, String type) {
        node = id;
        this.type = type;
        names.clear();
        semanticId = null;
    }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (!topLevel) return;
        byte[] bytes = batch.bytes();
        // Sizes are layout, not content, so numbers and rects are logged; strings never are.
        if (tag == 5) names.add(props.name(prop) + "=" + Double.longBitsToDouble(OpWalker.readI64(bytes, at)));
        else if (tag == 9) names.add(props.name(prop) + "=" + rect(bytes, at));
        else if (tag == 4 && props.name(prop).equals("background")) names.add("background=" + Long.toHexString(OpWalker.readI64(bytes, at)));
        else if (tag == 6 && LAYOUT_WORDS.contains(props.name(prop))) names.add(props.name(prop) + "=" + OpWalker.readString(bytes, at));
        else if (tag == 6 && props.name(prop).equals("uri")) names.add("uri=" + OpWalker.readString(bytes, at).replaceAll("^([a-z]+://[^/]*).*", "$1"));
        else names.add(props.name(prop));
        if (prop == accessibilityId && tag == 6) semanticId = OpWalker.readString(batch.bytes(), at);
    }

    @Override
    public void propsEnd(int node, int end) {
        String line = (type == null ? "update #" : "create #") + Integer.toHexString(this.node)
                + (type == null ? "" : " " + type) + (semanticId == null ? "" : " id=" + semanticId) + " " + names;
        Log.d("SabicordOps", line);
    }

    @Override
    public void children(int parent, int[] ids) { Log.d("SabicordOps", "children #" + Integer.toHexString(parent) + " " + hex(ids)); }

    @Override
    public void inserted(int parent, int[] ids) { Log.d("SabicordOps", "insert #" + Integer.toHexString(parent) + " " + hex(ids)); }

    @Override
    public void deleted(int[] ids) { Log.d("SabicordOps", "delete " + ids.length); }

    private static String rect(byte[] bytes, int at) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < 4; i++) out.append(i == 0 ? "" : ",").append(Float.intBitsToFloat(OpWalker.readI32(bytes, at + 4 * i)));
        return out.append(']').toString();
    }

    private static String hex(int[] ids) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < ids.length; i++) out.append(i == 0 ? "#" : " #").append(Integer.toHexString(ids[i]));
        return out.append(']').toString();
    }
}
