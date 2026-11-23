package app.sabicord.plugins;

import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.Batch;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;

/**
 * Plugins' reach into Phoenix's UI: buttons cloned next to Discord's own ({@code ui.addButton}) and pressing Discord's
 * nodes ({@code navigation.*}). Settings opens through Phoenix's {@code discord://app/settings} deep link.
 *
 * Buttons follow the same rules as the Sabicord Settings section: a copy of a live node (so it matches the theme and
 * layout) with ids in {@code 0x5…}, appended only after the guest's children, re-appended when the guest replaces that
 * list, deleted with the parent. Copies keep the original's {@code on} events, so the host hit-tests and reports taps on
 * them like on Discord's own buttons; {@link #filter} takes those events out of {@code WasmRuntime.nativeDispatch}
 * before the guest sees ids it does not know. Presses on Discord's nodes are injected as the batch the host sends for
 * a tap, on the thread it delivers taps on: {@code press} on a button, {@code rowPress} with {@code {index, epoch}} on a list.
 */
public final class UiBridge implements OpVisitor {
    private static final int FIRST_ID = 0x58000000;
    private static final int LAST_ID = 0x5fffffff;
    /** Props a copy drops: gestures and the motion/portal state that belong to the original. */
    private static final String[] DROPPED = {"worklet", "panWorklet", "panWorkletAxis", "viewMotion", "portalSlot",
            "longPressHaptic", "accessibilityActions"};

    /** A button a plugin asked for. */
    private static final class Button {
        final int callback;
        final String after;
        final String icon;
        final String label;
        // Guest thread.
        int parent = -1;
        int root = -1;
        int[] owned = new int[0];

        Button(int callback, String after, String icon, String label) {
            this.callback = callback;
            this.after = after;
            this.icon = icon;
            this.label = label;
        }
    }

    private static final class Node {
        final String type;
        final List<int[]> props = new ArrayList<>();
        int end;

        Node(String type) { this.type = type; }
    }

    private final int accessibilityId, accessibilityLabel, uriProp, epochProp, indexProp;
    private final int pressEvent, rowPressEvent;
    private final Set<Integer> dropped = new HashSet<>();
    private final Diagnostics diagnostics;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Button> buttons = new CopyOnWriteArrayList<>();
    private int nextId = FIRST_ID;

    // Index of the live tree, written on the guest thread and read on others.
    private final Map<String, Integer> semantic = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> parentOf = new ConcurrentHashMap<>();
    private final Map<Integer, String> types = new ConcurrentHashMap<>();
    private final Map<Integer, String> uris = new ConcurrentHashMap<>();
    /** Lists' full child lists and data epochs: a row press names the row by index and the epoch it was drawn in. */
    private final Map<Integer, int[]> listChildren = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> epochs = new ConcurrentHashMap<>();
    /** Our nodes, by the callback of the button they belong to. */
    private final Map<Integer, Integer> ownedBy = new ConcurrentHashMap<>();

    // This batch.
    private final Map<Integer, Node> created = new HashMap<>();
    private final Map<Integer, int[]> childLists = new HashMap<>();
    private final Set<Integer> deletedNow = new HashSet<>();
    private int creating = -1;

    private volatile long runtimeHandle;
    private volatile Method dispatch;
    /** The thread the host delivers events on ({@code wasm-guest}); the guest only acts on events from it. */
    private volatile Handler guest;
    private volatile IntConsumer onButton;

    public UiBridge(PropTable props, Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
        accessibilityId = props.id("accessibilityId");
        accessibilityLabel = props.id("accessibilityLabel");
        uriProp = props.id("uri");
        epochProp = props.id("epoch");
        indexProp = props.id("index");
        pressEvent = props.id("press");
        rowPressEvent = props.id("rowPress");
        for (String name : DROPPED) if (props.id(name) >= 0) dropped.add(props.id(name));
    }

    /** What a tap on a plugin button calls (with the button's callback id). */
    public void setOnButton(IntConsumer onButton) { this.onButton = onButton; }

    /** Remembers the runtime handle and dispatch method seen on {@code WasmRuntime.nativeDispatch}. */
    public void sawDispatch(long handle, Method method) {
        runtimeHandle = handle;
        if (guest == null && Looper.myLooper() != null && Looper.myLooper() != Looper.getMainLooper()) guest = new Handler(Looper.myLooper());
        dispatch = method;
    }

    /**
     * The dispatch frame without events on our nodes (null when there are none, empty when nothing is left). A press on
     * a button runs its plugin callback. Runs on the thread that delivers the tap.
     */
    public byte[] filter(byte[] frame) {
        if (ownedBy.isEmpty()) return null;
        return DispatchFilter.filter(frame, (node, event) -> {
            if (node < FIRST_ID || node > LAST_ID) return false;
            Integer callback = ownedBy.get(node);
            IntConsumer handler = onButton;
            if (event == pressEvent && callback != null && handler != null) handler.accept(callback);
            return true;
        });
    }

    // ---- plugin calls (plugin thread) -----------------------------------------------------------------------------

    /** A button after the node with semantic id {@code after}; shows up the next time Discord builds that screen. */
    public void addButton(int callback, String after, String icon, String label) {
        buttons.add(new Button(callback, after, icon, label));
    }

    /** Presses a node by semantic id; false when it is not on screen. */
    public boolean pressSemantic(String id) {
        Integer node = semantic.get(id);
        return node != null && press(node);
    }

    /** Opens a server, or Favorites for {@code @favorites}, by pressing its item on the server rail. */
    public boolean openGuild(String guild) {
        if (!"@favorites".equals(guild)) return pressSemantic("navigation.server:" + guild);
        // The Favorites item has no semantic id: it is the rail row drawn with the star icon.
        for (Map.Entry<Integer, String> entry : uris.entrySet()) {
            if (!"res://ic_mana_star".equals(entry.getValue()) || entry.getKey() >= FIRST_ID) continue;
            Integer row = entry.getKey();
            for (int depth = 0; row != null && depth < 12; depth++) {
                Integer parent = parentOf.get(row);
                int[] rows = parent == null ? null : listChildren.get(parent);
                if (rows != null) {
                    for (int index = 0; index < rows.length; index++) if (rows[index] == row) return pressRow(parent, index);
                    break;
                }
                row = parent;
            }
        }
        return false;
    }

    /** Opens Discord's Settings through Phoenix's own deep link, the route its links into Settings take. */
    public boolean openSettings() { return DeepLink.open("settings", diagnostics); }

    private boolean press(int node) {
        return send(DispatchFilter.batch(new int[][] {{node, pressEvent}}, new byte[] {8, 0, 0, 0, 0}));
    }

    /** A tap on row {@code index} of {@code list}, as the host reports it. */
    private boolean pressRow(int list, int index) {
        byte[] payload = new byte[19];
        payload[0] = 8;
        DispatchFilter.putI32(payload, 1, 2);
        putField(payload, 5, indexProp, index);
        putField(payload, 12, epochProp, epochs.getOrDefault(list, 0));
        return send(DispatchFilter.batch(new int[][] {{list, rowPressEvent}}, payload));
    }

    /** An object field: u16 key, then an i32 value. */
    private static void putField(byte[] out, int at, int key, int value) {
        out[at] = (byte) key;
        out[at + 1] = (byte) (key >>> 8);
        out[at + 2] = 3;
        DispatchFilter.putI32(out, at + 3, value);
    }

    private boolean send(byte[] frame) {
        Method method = dispatch;
        long handle = runtimeHandle;
        Handler thread = guest;
        if (method == null || handle == 0 || thread == null) return false;
        thread.post(() -> {
            try {
                method.invoke(null, handle, frame);
            } catch (Throwable error) {
                diagnostics.error("press", error);
            }
        });
        return true;
    }

    // ---- op stream (guest thread) ---------------------------------------------------------------------------------

    @Override
    public void create(int id, String type, int propsStart) {
        creating = id;
        created.put(id, new Node(type));
        types.put(id, type);
    }

    @Override
    public void update(int id) { creating = -1; }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (!topLevel) return;
        if (node == creating) created.get(node).props.add(new int[] {prop, tag, at});
        if (prop == epochProp && tag == 3) epochs.put(node, OpWalker.readI32(batch.bytes(), at));
        else if (prop == uriProp && tag == 6) uris.put(node, OpWalker.readString(batch.bytes(), at));
        else if (prop == accessibilityId && tag == 6) semantic.put(OpWalker.readString(batch.bytes(), at), node);
    }

    @Override
    public void propsEnd(int node, int end) {
        if (node == creating) created.get(node).end = end;
        creating = -1;
    }

    @Override
    public void children(int parent, int[] ids) {
        childLists.put(parent, ids);
        if ("list".equals(types.get(parent))) listChildren.put(parent, ids);
        for (int id : ids) parentOf.put(id, parent);
    }

    @Override
    public void inserted(int parent, int[] ids) {
        for (int id : ids) parentOf.put(id, parent);
        // Row indexes come from the list's full child list; after an edit it is unknown until the next full list.
        listChildren.remove(parent);
    }

    @Override
    public void deleted(int[] ids) {
        for (int id : ids) {
            deletedNow.add(id);
            parentOf.remove(id);
            types.remove(id);
            uris.remove(id);
            listChildren.remove(id);
            epochs.remove(id);
        }
        semantic.values().removeIf(deletedNow::contains);
    }

    @Override
    public void end(Batch batch) {
        try {
            OpWriter ops = new OpWriter();
            Map<Integer, List<Integer>> appendTo = new HashMap<>();
            for (Button button : buttons) {
                if (button.parent != -1 && deletedNow.contains(button.parent)) {
                    ops.delete(button.owned);
                    for (int id : button.owned) ownedBy.remove(id);
                    button.parent = button.root = -1;
                    button.owned = new int[0];
                }
                if (button.parent == -1) inject(button, batch, ops);
                if (button.parent != -1 && childLists.containsKey(button.parent)) {
                    appendTo.computeIfAbsent(button.parent, k -> new ArrayList<>()).add(button.root);
                }
            }
            for (Map.Entry<Integer, List<Integer>> entry : appendTo.entrySet()) {
                int[] guest = childLists.get(entry.getKey());
                int[] all = new int[guest.length + entry.getValue().size()];
                System.arraycopy(guest, 0, all, 0, guest.length);
                for (int i = 0; i < entry.getValue().size(); i++) all[guest.length + i] = entry.getValue().get(i);
                ops.children(entry.getKey(), all);
            }
            if (!ops.isEmpty()) batch.append(ops);
        } finally {
            created.clear();
            childLists.clear();
            deletedNow.clear();
            creating = -1;
        }
    }

    /** Clones the anchor's subtree as this button when the anchor and its parent's list came in this batch. */
    private void inject(Button button, Batch batch, OpWriter ops) {
        Integer anchor = semantic.get(button.after);
        if (anchor == null || !created.containsKey(anchor) || !complete(anchor)) return;
        Integer parent = parentOf.get(anchor);
        if (parent == null || !childLists.containsKey(parent)) return;
        List<Integer> ours = new ArrayList<>();
        boolean[] iconDone = {false};
        button.root = clone(anchor, batch.bytes(), ops, ours, button, iconDone, true);
        button.parent = parent;
        button.owned = new int[ours.size()];
        for (int i = 0; i < button.owned.length; i++) {
            button.owned[i] = ours.get(i);
            ownedBy.put(button.owned[i], button.callback);
        }
    }

    private boolean complete(int id) {
        if (!created.containsKey(id)) return false;
        int[] children = childLists.get(id);
        if (children != null) for (int child : children) if (!complete(child)) return false;
        return true;
    }

    private int clone(int id, byte[] bytes, OpWriter ops, List<Integer> ours, Button button, boolean[] iconDone, boolean root) {
        Node node = created.get(id);
        Props props = new Props();
        for (int i = 0; i < node.props.size(); i++) {
            int[] prop = node.props.get(i);
            int end = i + 1 < node.props.size() ? node.props.get(i + 1)[2] - 3 : node.end;
            if (!dropped.contains(prop[0])) props.copy(bytes, prop[0], prop[1], prop[2], end);
        }
        if (root) props.setString(accessibilityId, "sabicord.button." + button.callback).setString(accessibilityLabel, button.label);
        else props.remove(accessibilityId);
        if ("image".equals(node.type) && !iconDone[0]) {
            props.replaceString(uriProp, button.icon);
            iconDone[0] = true;
        }
        int copy = nextId++;
        ours.add(copy);
        ops.create(copy, node.type, props);
        int[] children = childLists.get(id);
        if (children != null) {
            int[] copies = new int[children.length];
            for (int i = 0; i < children.length; i++) copies[i] = clone(children[i], bytes, ops, ours, button, iconDone, false);
            ops.children(copy, copies);
        }
        return copy;
    }

    /** Icons by Valenced asset name ({@code StarIcon}) or Phoenix name ({@code res://ic_mana_star}). */
    public static String iconUri(String icon) {
        if (icon.startsWith("res://") || icon.startsWith("https://") || icon.startsWith("data:")) return icon;
        String name = icon.replaceAll("Icon$", "").replaceAll("([a-z0-9])([A-Z])", "$1_$2").replaceAll("([A-Z])([A-Z][a-z])", "$1_$2")
                .toLowerCase(java.util.Locale.ROOT).replace('-', '_');
        return "res://ic_mana_" + name;
    }
}
