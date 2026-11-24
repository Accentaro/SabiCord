package app.sabicord.plugins;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;

/** Applies plugin rules to the host's copy of a batch. The tree always reflects the guest's own ops. */
public final class Rules implements OpVisitor {
    private static final int FIRST_ID = 0x58000000, LAST_ID = 0x5fffffff;
    private static final Set<String> NODE_TYPES = Set.of("view", "text", "stack", "image");

    private static final class Rule {
        final String owner, selector;
        final boolean hide;
        final Map<Integer, Object> patch;
        final JSONObject element;
        final int callback;
        final Map<Integer, Copy> copies = new HashMap<>();

        Rule(String owner, String selector, boolean hide, Map<Integer, Object> patch, JSONObject element, int callback) {
            this.owner = owner;
            this.selector = selector;
            this.hide = hide;
            this.patch = patch;
            this.element = element;
            this.callback = callback;
        }
    }

    private static final class Copy {
        final List<Integer> ids = new ArrayList<>();
        final int parent;

        Copy(int parent) { this.parent = parent; }
    }

    private final NodeTree tree;
    private final PropTable props;
    private final Events events;
    private final int semantic, label, uri, on;
    private final Set<Integer> omitted = new HashSet<>();
    private final Map<Integer, Rule> rules = new LinkedHashMap<>();
    private final List<Copy> retired = new ArrayList<>();
    private final Set<Integer> changed = new HashSet<>();
    private final Set<Integer> childLists = new HashSet<>();
    private final Set<Integer> hiddenParents = new HashSet<>();
    private Map<Integer, Map<Integer, Object>> activePatches = new HashMap<>();
    private Map<Integer, List<Integer>> activeLists = new HashMap<>();
    private int nextRule;
    private int nextNode = FIRST_ID;

    public Rules(NodeTree tree, PropTable props, Events events) {
        this.tree = tree;
        this.props = props;
        this.events = events;
        semantic = props.id("accessibilityId");
        label = props.id("accessibilityLabel");
        uri = props.id("uri");
        on = props.id("on");
        for (String name : List.of("accessibilityActions", "accessibilityId", "longPressHaptic", "worklet",
                "panWorklet", "panWorkletAxis", "viewMotion", "portalSlot", "on")) omitted.add(props.id(name));
    }

    public int register(String owner, String selector, String action, JSONObject data, int callback) {
        if (selector.isEmpty()) throw new IllegalArgumentException("empty selector");
        Map<Integer, Object> patch = Map.of();
        JSONObject element = null;
        switch (action) {
            case "patch":
                patch = patch(data);
                break;
            case "hide":
                break;
            case "add":
                if (!data.optBoolean("clone") && !NODE_TYPES.contains(data.optString("type"))) {
                    throw new IllegalArgumentException("unsupported node type");
                }
                patch(data.optJSONObject("props"));
                element = data;
                break;
            default:
                throw new IllegalArgumentException("unknown UI rule");
        }
        synchronized (tree) {
            int id = ++nextRule;
            rules.put(id, new Rule(owner, selector, action.equals("hide"), patch, element, callback));
            return id;
        }
    }

    public void remove(String owner, int id) {
        synchronized (tree) {
            Rule rule = rules.get(id);
            if (rule == null || !rule.owner.equals(owner)) return;
            retired.addAll(rule.copies.values());
            rules.remove(id);
        }
    }

    private Map<Integer, Object> patch(JSONObject data) {
        Map<Integer, Object> result = new LinkedHashMap<>();
        if (data == null) return result;
        data.keys().forEachRemaining(name -> {
            int key = props.id(name);
            Object value = data.opt(name);
            if (key < 0 || omitted.contains(key)) throw new IllegalArgumentException("unsupported property: " + name);
            if (value != JSONObject.NULL && !(value instanceof String || value instanceof Boolean || value instanceof Number)) {
                throw new IllegalArgumentException("expected a scalar property: " + name);
            }
            result.put(key, value);
        });
        return result;
    }

    @Override
    public void create(int id, String type, int start) { changed.add(id); }

    @Override
    public void update(int id) { changed.add(id); }

    @Override
    public void children(int parent, int[] ids) { childLists.add(parent); }

    @Override
    public void childEditsEnd(Batch batch, int parent, int start, int end) {
        NodeTree.Node node = tree.get(parent);
        if (node != null && hiddenParents.contains(parent)) {
            batch.replace(start, end, new OpWriter().children(parent, node.children));
        }
        childLists.add(parent);
    }

    @Override
    public void end(Batch batch) {
        try {
            OpWriter ops = new OpWriter();
            Map<Integer, Map<Integer, Object>> patches = new HashMap<>();
            Map<Integer, List<Integer>> lists = new LinkedHashMap<>();
            Set<Integer> hidden = new HashSet<>();
            for (Rule rule : rules.values()) {
                Set<Integer> live = new HashSet<>();
                for (NodeTree.Node node : tree.find(rule.selector)) {
                    if (!rule.patch.isEmpty()) patches.computeIfAbsent(node.id, ignored -> new LinkedHashMap<>()).putAll(rule.patch);
                    if (rule.hide && node.parent != 0) {
                        lists.computeIfAbsent(node.parent, ignored -> new ArrayList<>());
                        hidden.add(node.id);
                    }
                    if (rule.element != null) append(rule, node, live, lists, ops);
                }
                rule.copies.entrySet().removeIf(entry -> {
                    if (live.contains(entry.getKey())) return false;
                    retired.add(entry.getValue());
                    return true;
                });
            }
            applyPatches(patches, ops);
            applyLists(lists, hidden, ops);
            for (Copy copy : retired) {
                ops.delete(copy.ids.stream().mapToInt(Integer::intValue).toArray());
                for (int id : copy.ids) events.release(id);
            }
            retired.clear();
            if (!ops.isEmpty()) batch.append(ops);
        } finally {
            changed.clear();
            childLists.clear();
        }
    }

    private void applyPatches(Map<Integer, Map<Integer, Object>> patches, OpWriter ops) {
        Set<Integer> affected = new HashSet<>(activePatches.keySet());
        affected.addAll(patches.keySet());
        for (int id : affected) {
            NodeTree.Node node = tree.get(id);
            if (node == null) continue;
            Map<Integer, Object> before = activePatches.getOrDefault(id, Map.of());
            Map<Integer, Object> after = patches.getOrDefault(id, Map.of());
            if (!changed.contains(id) && before.equals(after)) continue;
            Props values = new Props();
            for (int key : before.keySet()) if (!after.containsKey(key)) values.set(key, node.props.get(key));
            encode(values, after, node);
            if (!values.isEmpty()) ops.update(id, values);
        }
        activePatches = patches;
    }

    private void applyLists(Map<Integer, List<Integer>> lists, Set<Integer> hidden, OpWriter ops) {
        for (Map.Entry<Integer, List<Integer>> entry : lists.entrySet()) {
            NodeTree.Node parent = tree.get(entry.getKey());
            int[] children = Arrays.copyOf(parent.children, parent.children.length + entry.getValue().size());
            int count = 0;
            for (int child : parent.children) {
                if (hidden.contains(child)) hiddenParents.add(parent.id);
                else children[count++] = child;
            }
            for (int child : entry.getValue()) children[count++] = child;
            entry.getValue().clear();
            for (int i = 0; i < count; i++) entry.getValue().add(children[i]);
            if (childLists.contains(parent.id) || !entry.getValue().equals(activeLists.get(parent.id))) {
                ops.children(parent.id, Arrays.copyOf(children, count));
            }
        }
        for (int id : activeLists.keySet()) {
            if (!lists.containsKey(id) && tree.get(id) != null) ops.children(id, tree.get(id).children);
        }
        hiddenParents.removeIf(id -> {
            NodeTree.Node parent = tree.get(id);
            if (parent == null || !lists.containsKey(id)) return true;
            for (int child : parent.children) if (hidden.contains(child)) return false;
            return true;
        });
        activeLists = lists;
    }

    private void append(Rule rule, NodeTree.Node node, Set<Integer> live, Map<Integer, List<Integer>> lists, OpWriter ops) {
        boolean clone = rule.element.optBoolean("clone");
        int parent = clone ? node.parent : node.id;
        if (tree.get(parent) == null || (clone && !complete(node, new HashSet<>()))) return;
        live.add(node.id);
        Copy copy = rule.copies.get(node.id);
        if (copy == null || copy.parent != parent) {
            if (copy != null) retired.add(copy);
            copy = new Copy(parent);
            Props values = new Props();
            encode(values, patch(rule.element.optJSONObject("props")), clone ? node : null);
            if (clone) clone(node, copy, ops, rule, true, new boolean[1], values);
            else create(copy, ops, rule, rule.element.optString("type"), values);
            rule.copies.put(node.id, copy);
        }
        lists.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(copy.ids.get(0));
    }

    private boolean complete(NodeTree.Node node, Set<Integer> visited) {
        if (node == null || !visited.add(node.id)) return false;
        for (int child : node.children) if (!complete(tree.get(child), visited)) return false;
        return true;
    }

    private int clone(NodeTree.Node node, Copy copy, OpWriter ops, Rule rule, boolean root, boolean[] iconDone, Props overrides) {
        Props values = new Props();
        node.props.forEach((key, property) -> {
            if (!omitted.contains(key)) values.set(key, property);
        });
        if (root) values.merge(overrides);
        if (!iconDone[0] && "image".equals(node.type) && rule.element.has("icon")) {
            values.setString(uri, rule.element.optString("icon"));
            iconDone[0] = true;
        }
        int id = root ? create(copy, ops, rule, node.type, values) : create(copy, ops, null, node.type, values);
        if (node.children.length != 0) {
            int[] children = new int[node.children.length];
            for (int i = 0; i < children.length; i++) {
                children[i] = clone(tree.get(node.children[i]), copy, ops, rule, false, iconDone, overrides);
            }
            ops.children(id, children);
        }
        return id;
    }

    private int create(Copy copy, OpWriter ops, Rule rule, String type, Props values) {
        if (nextNode > LAST_ID) throw new IllegalStateException("injected node range exhausted");
        int id = nextNode++;
        copy.ids.add(id);
        int callback = rule == null ? 0 : rule.callback;
        if (rule != null) {
            values.setString(semantic, "sabicord.node." + id);
            if (rule.element.has("label")) values.setString(label, rule.element.optString("label"));
            if (callback != 0) values.setStringArray(on, "press");
        }
        events.own(id, callback);
        ops.create(id, type, values);
        return id;
    }

    private void encode(Props values, Map<Integer, Object> patch, NodeTree.Node node) {
        patch.forEach((key, value) -> {
            NodeTree.Property original = node == null ? null : node.props.get(key);
            if (value == JSONObject.NULL) values.set(key, null);
            else if (value instanceof String) values.setString(key, (String) value);
            else if (value instanceof Boolean) values.setBoolean(key, (Boolean) value);
            else {
                Number number = (Number) value;
                if (original != null && (original.tag == 3 || original.tag == 4)) values.setInteger(key, number.longValue(), original.tag);
                else values.setDouble(key, number.doubleValue());
            }
        });
    }
}
