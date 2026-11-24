package app.sabicord.plugins;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.TreeSelector;

/** Routes native view events and sends navigation presses on Phoenix's event thread. */
public final class Events {
    private static final byte[] EMPTY_OBJECT = {8, 0, 0, 0, 0};

    private static final class Listener {
        final String owner;
        final TreeSelector selector;
        final int event, callback;
        final boolean intercept;

        Listener(String owner, TreeSelector selector, int event, int callback, boolean intercept) {
            this.owner = owner;
            this.selector = selector;
            this.event = event;
            this.callback = callback;
            this.intercept = intercept;
        }
    }

    private final NodeTree tree;
    private final PropTable props;
    private final Diagnostics diagnostics;
    private final int press, longPress, rowPress, indexKey, epochKey, uriKey;
    private final Map<Integer, Map<Integer, Integer>> owned = new HashMap<>();
    private final Map<Integer, Listener> listeners = new HashMap<>();
    private final ArrayDeque<JSONObject> trace = new ArrayDeque<>();
    private long traceUntil;
    private int nextListener;

    private volatile BiConsumer<Integer, String> callback;
    private volatile Handler guest;
    private volatile Method dispatch;
    private volatile long handle;

    public Events(NodeTree tree, PropTable props, Diagnostics diagnostics) {
        this.tree = tree;
        this.props = props;
        this.diagnostics = diagnostics;
        press = props.id("press");
        longPress = props.id("longPress");
        rowPress = props.id("rowPress");
        indexKey = props.id("index");
        epochKey = props.id("epoch");
        uriKey = props.id("uri");
    }

    public void setCallback(BiConsumer<Integer, String> callback) { this.callback = callback; }

    public void sawDispatch(long handle, Method method) {
        this.handle = handle;
        dispatch = method;
        Looper looper = Looper.myLooper();
        if (guest == null && looper != null && looper != Looper.getMainLooper()
                && Thread.currentThread().getName().equals("wasm-guest")) guest = new Handler(looper);
    }

    public int listen(String owner, TreeSelector selector, String name, int callbackId, boolean intercept) {
        int event = props.id(name);
        if (event < 0) throw new IllegalArgumentException("unknown event");
        synchronized (tree) {
            int id = ++nextListener;
            listeners.put(id, new Listener(owner, selector, event, callbackId, intercept));
            return id;
        }
    }

    public void remove(String owner, int id) {
        synchronized (tree) {
            Listener listener = listeners.get(id);
            if (listener != null && listener.owner.equals(owner)) listeners.remove(id);
        }
    }

    void own(int node, Map<Integer, Integer> callbacks) { owned.put(node, callbacks); }

    void release(int node) { owned.remove(node); }

    public byte[] filter(byte[] frame) {
        synchronized (tree) {
            if (traceUntil != 0 && SystemClock.elapsedRealtime() >= traceUntil) traceUntil = 0;
            if (owned.isEmpty() && listeners.isEmpty() && traceUntil == 0) return null;
            return DispatchFilter.filter(frame, this::drop);
        }
    }

    public JSONArray trace() {
        synchronized (tree) {
            JSONArray result = new JSONArray(trace);
            trace.clear();
            traceUntil = SystemClock.elapsedRealtime() + 15_000;
            return result;
        }
    }

    private boolean drop(int id, int event) {
        if (traceUntil != 0) {
            if (trace.size() >= 128) trace.removeFirst();
            try {
                trace.addLast(new JSONObject().put("nodeId", id).put("event", props.name(event)));
            } catch (JSONException error) {
                throw new IllegalStateException(error);
            }
        }
        Map<Integer, Integer> ownCallbacks = owned.get(id);
        BiConsumer<Integer, String> handler = callback;
        if (ownCallbacks != null) {
            Integer ownCallback = ownCallbacks.get(event);
            if (ownCallback != null && handler != null) handler.accept(ownCallback, null);
            return true;
        }
        NodeTree.Node node = tree.get(id);
        if (node == null) return false;
        boolean intercept = false;
        for (Listener listener : listeners.values()) {
            if (listener.event != event || !listener.selector.find(tree).contains(node)) continue;
            if (handler != null) handler.accept(listener.callback, Integer.toString(id));
            intercept |= listener.intercept;
        }
        return intercept;
    }

    private boolean pressSemantic(String selector) { return emit(new TreeSelector(selector), "press"); }

    public boolean emit(TreeSelector selector, String name) {
        int event = props.id(name);
        if (event != press && event != longPress) throw new IllegalArgumentException("expected a press event");
        synchronized (tree) {
            List<NodeTree.Node> matches = selector.find(tree);
            if (matches.isEmpty() || event < 0) return false;
            return send(DispatchFilter.batch(new int[][] {{matches.get(matches.size() - 1).id, event}}, EMPTY_OBJECT));
        }
    }

    public boolean openGuild(String guild) {
        if (!"@favorites".equals(guild)) return pressSemantic("navigation.server:" + guild);
        synchronized (tree) {
            for (NodeTree.Node node : tree.nodes()) {
                if (!"res://ic_mana_star".equals(node.string(uriKey))) continue;
                NodeTree.Node child = node;
                for (NodeTree.Node parent = tree.get(child.parent); parent != null; parent = tree.get(child.parent)) {
                    if ("list".equals(parent.type)) {
                        for (int i = 0; i < parent.children.length; i++) {
                            if (parent.children[i] == child.id) return pressRow(parent, i);
                        }
                        break;
                    }
                    child = parent;
                }
            }
            return false;
        }
    }

    public boolean openSettings() { return DeepLink.open("settings", diagnostics); }

    private boolean pressRow(NodeTree.Node list, int index) {
        byte[] payload = new byte[19];
        payload[0] = 8;
        DispatchFilter.putI32(payload, 1, 2);
        putField(payload, 5, indexKey, index);
        putField(payload, 12, epochKey, list.integer(epochKey, 0));
        return send(DispatchFilter.batch(new int[][] {{list.id, rowPress}}, payload));
    }

    private static void putField(byte[] out, int at, int key, int value) {
        out[at] = (byte) key;
        out[at + 1] = (byte) (key >>> 8);
        out[at + 2] = 3;
        DispatchFilter.putI32(out, at + 3, value);
    }

    private boolean send(byte[] frame) {
        Method method = dispatch;
        long runtime = handle;
        if (method == null || runtime == 0) return false;
        return postGuest(() -> {
            try {
                method.invoke(null, runtime, frame);
            } catch (ReflectiveOperationException error) {
                diagnostics.error("press", error);
            }
        });
    }

    boolean postGuest(Runnable task) {
        Handler thread = guest;
        return thread != null && thread.post(task);
    }
}
