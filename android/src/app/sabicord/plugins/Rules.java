package app.sabicord.plugins;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;
import app.sabicord.bridge.TreeSelector;
import app.sabicord.Diagnostics;
import app.sabicord.settings.OwnedControls;
import app.sabicord.theme.CompiledTheme;

/** Applies plugin rules to the host's copy of a batch. The tree always reflects the guest's own ops. */
public final class Rules implements OpVisitor {
    private static final class Rule {
        final String owner;
        final TreeSelector selector;
        final boolean hide;
        final Map<Integer, RuleValues.Value> patch;
        final Templates.Element element;
        final Slide slide;
        final Map<Integer, Templates.Copy> copies = new HashMap<>();

        Rule(String owner, TreeSelector selector, boolean hide, Map<Integer, RuleValues.Value> patch, Templates.Element element, Slide slide) {
            this.owner = owner;
            this.selector = selector;
            this.hide = hide;
            this.patch = patch;
            this.element = element;
            this.slide = slide;
        }
    }

    private static final class Slide {
        final int key;
        final int[][] paths;
        final Motion.Timing timing;

        Slide(JSONObject options, RuleValues values) {
            key = values.key(options.optString("prop"));
            JSONObject animation = options.optJSONObject("motion");
            timing = new Motion.Timing(animation == null ? new JSONObject() : animation);
            JSONArray children = options.optJSONArray("children");
            if (children == null) throw new IllegalArgumentException("expected paths to slide");
            paths = new int[children.length()][];
            for (int i = 0; i < paths.length; i++) {
                JSONArray path = children.optJSONArray(i);
                if (path == null || path.length() > 32) throw new IllegalArgumentException("invalid slide path");
                paths[i] = new int[path.length()];
                for (int j = 0; j < paths[i].length; j++) paths[i][j] = path.optInt(j, -1);
            }
        }
    }

    private final NodeTree tree;
    private final Events events;
    private final Diagnostics diagnostics;
    private final RuleValues values;
    private final Templates templates;
    private final OwnedControls controls;
    private final Motion motion = new Motion();
    private final Set<Integer> omitted = new HashSet<>();
    private final Map<Integer, Rule> rules = new LinkedHashMap<>();
    private final List<Templates.Copy> retired = new ArrayList<>();
    private final Set<Integer> changed = new HashSet<>();
    private final Set<Integer> childLists = new HashSet<>();
    private final Set<Integer> hiddenParents = new HashSet<>();
    private Map<Integer, Map<Integer, Object>> activePatches = new HashMap<>();
    private Map<Integer, List<Integer>> activeLists = new HashMap<>();
    private int nextRule;
    private BiConsumer<String, String> missing;
    private final AtomicBoolean refreshPending = new AtomicBoolean();
    private volatile Object host;
    private volatile Method apply;

    public Rules(NodeTree tree, PropTable props, Events events, Diagnostics diagnostics) {
        this.tree = tree;
        this.events = events;
        this.diagnostics = diagnostics;
        values = new RuleValues(tree, props);
        for (String name : new String[] {"accessibilityActions", "accessibilityId", "longPressHaptic", "worklet",
                "panWorklet", "panWorkletAxis", "viewMotion", "portalSlot", "on"}) omitted.add(props.id(name));
        controls = new OwnedControls(events::deliver, diagnostics);
        templates = new Templates(tree, props, events, motion, controls, omitted);
    }

    public void apply(HostViews views, CompiledTheme theme) {
        motion.apply(views);
        controls.apply(views, theme);
    }

    public void setMissingReporter(BiConsumer<String, String> report) { missing = report; }

    public void bind(Object host, Method apply) {
        if (this.host == host) return;
        apply.setAccessible(true);
        this.apply = apply;
        this.host = host;
    }

    /** Reconciles live rules on the guest thread even when Phoenix is idle. */
    public boolean refresh() {
        Object target = host;
        Method method = apply;
        if (target == null || method == null) return false;
        if (!refreshPending.compareAndSet(false, true)) return true;
        boolean posted = events.postGuest(() -> {
            refreshPending.set(false);
            try {
                byte[] empty = new byte[32];
                empty[0] = 1;
                method.invoke(target, empty, 1);
            } catch (ReflectiveOperationException error) {
                diagnostics.error("refresh UI rules", error);
            }
        });
        if (!posted) refreshPending.set(false);
        return posted;
    }

    public int register(String owner, TreeSelector selector, String action, JSONObject data, JSONObject options) {
        Map<Integer, RuleValues.Value> patch = Collections.emptyMap();
        Templates.Element element = null;
        switch (action) {
            case "patch":
                patch = values.compile(data);
                for (int key : patch.keySet()) {
                    if (omitted.contains(key)) throw new IllegalArgumentException("unsupported property");
                }
                break;
            case "hide":
                break;
            case "add":
                element = new Templates.Element(data, values);
                break;
            default:
                throw new IllegalArgumentException("unknown UI rule");
        }
        JSONObject slideOptions = options == null ? null : options.optJSONObject("slide");
        Slide slide = slideOptions == null ? null : new Slide(slideOptions, values);
        synchronized (tree) {
            int id = ++nextRule;
            rules.put(id, new Rule(owner, selector, action.equals("hide"), patch, element, slide));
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
            if (rules.isEmpty() && activePatches.isEmpty() && activeLists.isEmpty() && retired.isEmpty()) return;
            OpWriter ops = new OpWriter();
            Map<Integer, Map<Integer, Object>> patches = new HashMap<>();
            Map<Integer, Slide> slides = new HashMap<>();
            Map<Integer, List<Integer>> lists = new LinkedHashMap<>();
            Set<Integer> hidden = new HashSet<>();
            for (Rule rule : rules.values()) {
                Set<Integer> live = new HashSet<>();
                List<NodeTree.Node> matches = rule.selector.find(tree);
                if (matches.isEmpty() && missing != null) {
                    String target = rule.selector.unresolved(tree);
                    if (target != null) missing.accept(rule.owner, target);
                }
                for (NodeTree.Node node : matches) {
                    if (!rule.patch.isEmpty()) {
                        patches.computeIfAbsent(node.id, ignored -> new LinkedHashMap<>()).putAll(RuleValues.resolve(rule.patch, node));
                        if (rule.slide != null) slides.put(node.id, rule.slide);
                    }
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
            applyPatches(patches, slides, ops);
            applyLists(lists, hidden, ops);
            for (Templates.Copy copy : retired) templates.delete(copy, ops);
            retired.clear();
            if (!ops.isEmpty()) batch.append(ops);
        } finally {
            changed.clear();
            childLists.clear();
        }
    }

    private void applyPatches(Map<Integer, Map<Integer, Object>> patches, Map<Integer, Slide> slides, OpWriter ops) {
        Set<Integer> affected = new HashSet<>(activePatches.keySet());
        affected.addAll(patches.keySet());
        for (int id : affected) {
            NodeTree.Node node = tree.get(id);
            if (node == null) continue;
            Map<Integer, Object> before = activePatches.getOrDefault(id, Collections.emptyMap());
            Map<Integer, Object> after = patches.getOrDefault(id, Collections.emptyMap());
            if (!changed.contains(id) && before.equals(after)) continue;
            Props values = new Props();
            for (int key : before.keySet()) if (!after.containsKey(key)) values.set(key, node.props.get(key));
            RuleValues.encode(values, after, node);
            if (!values.isEmpty()) ops.update(id, values);
            Slide slide = slides.get(id);
            if (slide != null && before.get(slide.key) instanceof List<?> && after.get(slide.key) instanceof List<?>) {
                float previous = (Float) ((List<?>) before.get(slide.key)).get(0);
                float current = (Float) ((List<?>) after.get(slide.key)).get(0);
                if (previous != current) for (int[] path : slide.paths) {
                    NodeTree.Node child = TreeSelector.descend(tree, node, path);
                    if (child != null) motion.shift(child.id, previous - current, slide.timing);
                }
            }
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
        Templates.Element element = rule.element;
        int parent = element.sibling ? node.parent : node.id;
        if (tree.get(parent) == null || !element.ready(node)) return;
        NodeTree.Node source = templates.source(element, node);
        if (element.template != null && source == null) return;
        int templateId = source == null ? 0 : source.id;
        Templates.Copy copy = rule.copies.get(node.id);
        if (copy == null || copy.parent != parent || copy.template != templateId) {
            if (copy != null) retired.add(copy);
            copy = templates.create(element, parent, source, ops);
            if (copy == null) {
                rule.copies.remove(node.id);
                return;
            }
            rule.copies.put(node.id, copy);
        } else {
            templates.refresh(copy, ops);
        }
        live.add(node.id);
        lists.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(copy.ids.get(0));
    }
}
