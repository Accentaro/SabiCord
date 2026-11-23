package app.sabicord.settings;

import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;

/**
 * Adds a "Sabicord" section at the top of Discord's Settings, with a Customization row (themes, fonts, icons) and a
 * Plugins row.
 *
 * Everything is cloned from live nodes of the same batch, so it matches Phoenix's layout and the active theme: the
 * section and its header from the section holding the Account row, each row (and divider) from the Appearance row.
 * Our nodes may only be appended after the guest's children, so the section is appended to the block that comes
 * before the Account section (the search bar), which puts it first in the list.
 *
 * Rows carry no {@code on} prop, so the guest never hears of them; taps are handled on the host's views. When the
 * guest replaces the host block's children, the section is appended again; when it deletes that block, our nodes are
 * deleted too (the host does not delete recursively).
 */
public final class SettingsEntry implements OpVisitor {
    /** The rows of our section. */
    public enum Row {
        CUSTOMIZATION("Customization", "res://ic_mana_paintbrush_thick"),
        PLUGINS("Plugins", "res://ic_mana_puzzle_piece_plus");

        final String label;
        final String icon;

        Row(String label, String icon) {
            this.label = label;
            this.icon = icon;
        }

        String semanticId() { return "settings.row.sabicord." + name().toLowerCase(); }
    }

    /** Semantic ids of the nodes we clone (356.7). */
    static final String ROW_TEMPLATE = "settings.row.appearance";
    static final String SECTION_ANCHOR = "settings.row.account";
    private static final int FIRST_ID = 0x50000000;

    private static final class Node {
        final String type;
        final List<int[]> props = new ArrayList<>(); // key, tag, value offset
        int end;

        Node(String type) { this.type = type; }
    }

    private final int accessibilityId, accessibilityLabel, textProp, uriProp, onProp, gapProp, marginProp, heightProp,
            minHeightProp, absoluteProp;
    private final int[] radiusProps;
    private final Function<Row, String> status;
    private final BiConsumer<Row, View> open;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int nextId = FIRST_ID;

    // This batch.
    private final Map<Integer, Node> created = new HashMap<>();
    private final Map<Integer, int[]> childLists = new HashMap<>();
    private final List<Integer> editedParents = new ArrayList<>();
    private final Map<String, Integer> semantic = new HashMap<>();
    private int creating = -1;
    private boolean hostDeleted;

    // Across batches.
    private int host = -1;
    private int section = -1;
    private int[] owned = new int[0];
    private volatile Map<Integer, Row> rows = new HashMap<>();
    private final Map<Integer, WeakReference<View>> bound = new HashMap<>();

    /** {@code status} gives a row's value text; {@code open} shows its page. */
    public SettingsEntry(PropTable table, Function<Row, String> status, BiConsumer<Row, View> open) {
        this.status = status;
        this.open = open;
        accessibilityId = table.id("accessibilityId");
        accessibilityLabel = table.id("accessibilityLabel");
        textProp = table.id("text");
        uriProp = table.id("uri");
        onProp = table.id("on");
        gapProp = table.id("gap");
        marginProp = table.id("margin");
        heightProp = table.id("height");
        minHeightProp = table.id("minHeight");
        absoluteProp = table.id("absolute");
        radiusProps = new int[] {table.id("radiusTopLeft"), table.id("radiusTopRight"), table.id("radiusBottomLeft"),
                table.id("radiusBottomRight")};
    }

    // ---- op stream (guest thread) ---------------------------------------------------------------------------------

    @Override
    public void create(int id, String type, int propsStart) {
        creating = id;
        created.put(id, new Node(type));
    }

    @Override
    public void update(int id) { creating = -1; }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (!topLevel || node != creating) return;
        created.get(node).props.add(new int[] {prop, tag, at});
        if (prop == accessibilityId && tag == 6) semantic.put(OpWalker.readString(batch.bytes(), at), node);
    }

    @Override
    public void propsEnd(int node, int end) {
        if (node == creating) created.get(node).end = end;
        creating = -1;
    }

    @Override
    public void children(int parent, int[] ids) { childLists.put(parent, ids); }

    @Override
    public void inserted(int parent, int[] ids) { editedParents.add(parent); }

    @Override
    public void deleted(int[] ids) {
        for (int id : ids) if (id == host) hostDeleted = true;
    }

    @Override
    public void end(Batch batch) {
        try {
            OpWriter ops = new OpWriter();
            if (hostDeleted) {
                ops.delete(owned);
                host = section = -1;
                owned = new int[0];
                rows = new HashMap<>();
            }
            if (host == -1 && semantic.containsKey(ROW_TEMPLATE) && semantic.containsKey(SECTION_ANCHOR)) inject(batch, ops);
            else if (host != -1 && childLists.containsKey(host)) ops.children(host, append(childLists.get(host), section));
            if (!ops.isEmpty()) batch.append(ops);
        } finally {
            created.clear();
            childLists.clear();
            editedParents.clear();
            semantic.clear();
            creating = -1;
            hostDeleted = false;
        }
    }

    private void inject(Batch batch, OpWriter ops) {
        int template = semantic.get(ROW_TEMPLATE);
        int card = parentOf(semantic.get(SECTION_ANCHOR));
        int anchorSection = parentOf(card);
        int list = parentOf(anchorSection);
        if (card == -1 || anchorSection == -1 || list == -1) return;
        int[] sections = childLists.get(list);
        int[] sectionChildren = childLists.get(anchorSection);
        int index = indexOf(sections, anchorSection);
        if (index < 1 || sectionChildren.length < 2 || sectionChildren[sectionChildren.length - 1] != card) return;
        int target = sections[index - 1];
        int header = sectionChildren[0];
        // Every list we append to or copy must be complete in this batch; a later childEdits would index a list we
        // did not see.
        if (!childLists.containsKey(target) || editedParents.contains(target) || editedParents.contains(list)) return;
        if (!created.containsKey(anchorSection) || !created.containsKey(header) || !created.containsKey(card)) return;
        int templateGroup = parentOf(template);
        int divider = templateGroup == -1 ? -1 : dividerNear(childLists.get(templateGroup), template);
        if (!complete(template) || (divider != -1 && !complete(divider))) return;

        byte[] bytes = batch.bytes();
        List<Integer> ours = new ArrayList<>();
        Map<Integer, Row> rowIds = new HashMap<>();
        List<Integer> cardChildren = new ArrayList<>();
        for (Row row : Row.values()) {
            if (!cardChildren.isEmpty() && divider != -1) cardChildren.add(cloneTree(divider, bytes, ops, ours, null, new int[2]));
            int id = cloneTree(template, bytes, ops, ours, row, new int[2]);
            rowIds.put(id, row);
            cardChildren.add(id);
        }
        int cardClone = newNode(card, propsOf(card, bytes), ops, ours);
        ops.children(cardClone, toArray(cardChildren));
        int headerClone = newNode(header, propsOf(header, bytes).replaceString(textProp, "Sabicord"), ops, ours);
        // The list spaces its sections with a gap; inside the host block ours gets that space as a top margin. In
        // 356.7 the block before the Account section (the search bar) is a stack, whose children overlap, so the
        // margin also clears the tallest of the block's own children.
        Props sectionProps = propsOf(anchorSection, bytes);
        Double gap = created.containsKey(list) ? propsOf(list, bytes).getDouble(gapProp) : null;
        double top = gap == null ? 0 : gap;
        if (created.containsKey(target) && "stack".equals(created.get(target).type)) {
            double tallest = 0;
            for (int child : childLists.get(target)) {
                if (created.containsKey(child) && !hasProp(child, absoluteProp)) tallest = Math.max(tallest, tallestIn(child, bytes));
            }
            top += tallest;
        }
        if (top > 0) sectionProps.setRect(marginProp, 0, (float) top, 0, 0);
        int sectionClone = newNode(anchorSection, sectionProps, ops, ours);
        ops.children(sectionClone, new int[] {headerClone, cardClone});
        ops.children(target, append(childLists.get(target), sectionClone));

        host = target;
        section = sectionClone;
        owned = toArray(ours);
        rows = rowIds;
    }

    private int newNode(int like, Props props, OpWriter ops, List<Integer> ours) {
        int id = nextId++;
        ours.add(id);
        ops.create(id, created.get(like).type, props);
        return id;
    }

    /**
     * Writes a copy of a subtree with new ids. For a row, the first text becomes the label, the second the value
     * and the first image the icon; {@code counters} counts the texts and images seen so far.
     */
    private int cloneTree(int id, byte[] bytes, OpWriter ops, List<Integer> ours, Row row, int[] counters) {
        Node node = created.get(id);
        Props props = propsOf(id, bytes);
        if (row != null && counters[0] == 0 && counters[1] == 0 && props.has(accessibilityId)) {
            props.setString(accessibilityId, row.semanticId()).replaceString(accessibilityLabel, row.label).remove(onProp);
            // The card clips its corners, so rows need none of their own.
            for (int radius : radiusProps) props.remove(radius);
        }
        if (row != null && "text".equals(node.type)) {
            props.replaceString(textProp, counters[0] == 0 ? row.label : status.apply(row));
            counters[0]++;
        }
        if (row != null && "image".equals(node.type)) {
            if (counters[1] == 0) props.replaceString(uriProp, row.icon);
            counters[1]++;
        }
        int clone = nextId++;
        ours.add(clone);
        ops.create(clone, node.type, props);
        int[] children = childLists.get(id);
        if (children != null) {
            int[] cloned = new int[children.length];
            for (int i = 0; i < children.length; i++) cloned[i] = cloneTree(children[i], bytes, ops, ours, row, counters);
            ops.children(clone, cloned);
        }
        return clone;
    }

    /** The node's props as created in this batch. */
    private Props propsOf(int id, byte[] bytes) {
        Node node = created.get(id);
        Props props = new Props();
        for (int i = 0; i < node.props.size(); i++) {
            int[] prop = node.props.get(i);
            // A value ends where the next prop's key starts (2 key bytes + 1 tag byte before its value).
            int end = i + 1 < node.props.size() ? node.props.get(i + 1)[2] - 3 : node.end;
            props.copy(bytes, prop[0], prop[1], prop[2], end);
        }
        return props;
    }

    /** The largest height or min height declared in a subtree created in this batch. */
    private double tallestIn(int id, byte[] bytes) {
        if (!created.containsKey(id)) return 0;
        Props props = propsOf(id, bytes);
        double tallest = 0;
        for (int key : new int[] {heightProp, minHeightProp}) {
            Double value = props.getDouble(key);
            if (value != null) tallest = Math.max(tallest, value);
        }
        int[] children = childLists.get(id);
        if (children != null) for (int child : children) tallest = Math.max(tallest, tallestIn(child, bytes));
        return tallest;
    }

    /** Rows alternate with dividers; a divider is the neighbour without a semantic id. */
    private int dividerNear(int[] siblings, int row) {
        int index = indexOf(siblings, row);
        for (int candidate : new int[] {index + 1, index - 1}) {
            if (candidate < 0 || candidate >= siblings.length) continue;
            int id = siblings[candidate];
            if (complete(id) && !hasProp(id, accessibilityId)) return id;
        }
        return -1;
    }

    private boolean hasProp(int id, int prop) {
        for (int[] entry : created.get(id).props) if (entry[0] == prop) return true;
        return false;
    }

    /** True when the node and all its descendants were created in this batch. */
    private boolean complete(int id) {
        if (!created.containsKey(id)) return false;
        int[] children = childLists.get(id);
        if (children != null) for (int child : children) if (!complete(child)) return false;
        return true;
    }

    private int parentOf(int id) {
        for (Map.Entry<Integer, int[]> entry : childLists.entrySet()) if (indexOf(entry.getValue(), id) >= 0) return entry.getKey();
        return -1;
    }

    // ---- host views (after the host applied a batch) --------------------------------------------------------------

    /** Makes each row's host view open its page. */
    public void bind(HostViews views) {
        Map<Integer, Row> current = rows;
        if (current.isEmpty()) return;
        main.post(() -> {
            for (Map.Entry<Integer, Row> entry : current.entrySet()) {
                View view = views.get(entry.getKey());
                WeakReference<View> previous = bound.get(entry.getKey());
                if (view == null || (previous != null && previous.get() == view)) continue;
                bound.put(entry.getKey(), new WeakReference<>(view));
                Row row = entry.getValue();
                view.setClickable(true);
                view.setForeground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), null, null));
                view.setOnClickListener(v -> open.accept(row, v));
            }
        });
    }

    private static int indexOf(int[] ids, int id) {
        if (ids == null) return -1;
        for (int i = 0; i < ids.length; i++) if (ids[i] == id) return i;
        return -1;
    }

    private static int[] append(int[] ids, int id) {
        int[] out = new int[ids.length + 1];
        System.arraycopy(ids, 0, out, 0, ids.length);
        out[ids.length] = id;
        return out;
    }

    private static int[] toArray(List<Integer> ids) {
        int[] out = new int[ids.size()];
        for (int i = 0; i < out.length; i++) out[i] = ids.get(i);
        return out;
    }
}
