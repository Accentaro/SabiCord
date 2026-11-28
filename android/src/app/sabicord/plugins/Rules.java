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
    private static final class ChildLimit {
        final TreeSelector source;
        final int maximum;
        final String childType;

        ChildLimit(JSONObject data) {
            source = new TreeSelector(data.opt("children"));
            maximum = data.optInt("maximum", -1);
            childType = data.optString("childType");
            if (maximum < 0) throw new IllegalArgumentException("expected a non-negative child count");
        }
    }

    private static final class Rule {
        final String owner;
        final TreeSelector selector;
        final boolean hide, replace, fitScroll;
        final Map<Integer, RuleValues.Value> patch;
        final Templates.Element element;
        AvatarObserver avatars;
        final Slide slide;
        final ChildLimit childLimit;
        final Map<Integer, Templates.Copy> copies = new HashMap<>();

        Rule(String owner, TreeSelector selector, boolean hide, boolean replace, boolean fitScroll, Map<Integer, RuleValues.Value> patch,
                Templates.Element element, Slide slide, ChildLimit childLimit) {
            this.owner = owner;
            this.selector = selector;
            this.hide = hide;
            this.replace = replace;
            this.fitScroll = fitScroll;
            this.patch = patch;
            this.element = element;
            this.slide = slide;
            this.childLimit = childLimit;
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

    private static final class Exclusion {
        final String owner, semantic;

        Exclusion(String owner, String semantic) {
            this.owner = owner;
            this.semantic = semantic;
        }
    }

    private final NodeTree tree;
    private final Events events;
    private final Diagnostics diagnostics;
    private final RuleValues values;
    private final Templates templates;
    private final OwnedControls controls;
    private final Motion motion = new Motion();
    private final ScrollViewport scrollViewport = new ScrollViewport(this::refresh);
    private final int maxHeight;
    private volatile Set<Integer> fittedScrolls = Collections.emptySet();
    private final Set<Integer> omitted = new HashSet<>();
    private final Map<Integer, Rule> rules = new LinkedHashMap<>();
    private final Map<Integer, Exclusion> exclusions = new LinkedHashMap<>();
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
        maxHeight = props.id("maxHeight");
        values = new RuleValues(tree, props);
        for (String name : new String[] {"accessibilityActions", "accessibilityId", "longPressHaptic", "worklet",
                "panWorklet", "panWorkletAxis", "viewMotion", "portalSlot", "on"}) omitted.add(props.id(name));
        controls = new OwnedControls(events::deliver, diagnostics);
        templates = new Templates(tree, props, events, motion, controls, omitted);
    }

    public void apply(HostViews views, CompiledTheme theme) {
        scrollViewport.apply(views, fittedScrolls);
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
        ChildLimit childLimit = null;
        switch (action) {
            case "patch":
            case "rewriteText":
            case "copyColor":
                if (action.equals("patch")) patch = values.compile(data);
                else if (action.equals("rewriteText")) patch = values.compileText(data);
                else patch = values.copyColor(data);
                for (int key : patch.keySet()) {
                    if (omitted.contains(key)) throw new IllegalArgumentException("unsupported property");
                }
                break;
            case "hideIfChildCountAtMost":
                if (data == null) throw new IllegalArgumentException("expected a child count condition");
                childLimit = new ChildLimit(data);
                break;
            case "observeAvatars":
            case "hide":
            case "fitScrollViewport":
                break;
            case "add":
            case "replace":
                element = new Templates.Element(data, values);
                if ("replace".equals(action) && (element.template == null || element.sibling)) {
                    throw new IllegalArgumentException("replacement requires a template and destination group");
                }
                break;
            default:
                throw new IllegalArgumentException("unknown UI rule");
        }
        JSONObject slideOptions = options == null ? null : options.optJSONObject("slide");
        Slide slide = slideOptions == null ? null : new Slide(slideOptions, values);
        synchronized (tree) {
            int id = ++nextRule;
            Rule rule = new Rule(owner, selector, action.equals("hide"), action.equals("replace"),
                    action.equals("fitScrollViewport"), patch, element, slide, childLimit);
            if (action.equals("observeAvatars")) rule.avatars = new AvatarObserver(data.optInt("callback"), values.key("uri"));
            rules.put(id, rule);
            return id;
        }
    }

    public void remove(String owner, int id) {
        synchronized (tree) {
            Exclusion exclusion = exclusions.get(id);
            if (exclusion != null && exclusion.owner.equals(owner)) exclusions.remove(id);
            Rule rule = rules.get(id);
            if (rule == null || !rule.owner.equals(owner)) return;
            retired.addAll(rule.copies.values());
            rules.remove(id);
        }
    }

    /** Temporarily suspend an owner's presentation rules while a native scene is present. */
    public int excludeWhile(String owner, String semantic) {
        if (semantic.isEmpty()) throw new IllegalArgumentException("expected a native scene id");
        synchronized (tree) {
            int id = ++nextRule;
            exclusions.put(id, new Exclusion(owner, semantic));
            return id;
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
            Set<Integer> fitted = null;
            if (rules.isEmpty() && activePatches.isEmpty() && activeLists.isEmpty() && retired.isEmpty()) {
                fittedScrolls = Collections.emptySet();
                return;
            }
            OpWriter ops = new OpWriter();
            Map<Integer, Map<Integer, Object>> patches = new HashMap<>();
            Map<Integer, Slide> slides = new HashMap<>();
            Map<Integer, List<Integer>> lists = new LinkedHashMap<>();
            Set<Integer> hidden = new HashSet<>();
            Map<Rule, List<NodeTree.Node>> insertions = new LinkedHashMap<>();
            Map<ChildLimit, List<NodeTree.Node>> childLimits = null;
            Set<String> excluded = exclusions.isEmpty() ? Collections.emptySet() : new HashSet<>();
            for (Exclusion exclusion : exclusions.values()) {
                if (!tree.find(exclusion.semantic).isEmpty()) excluded.add(exclusion.owner);
            }
            for (Rule rule : rules.values()) {
                boolean suspended = excluded.contains(rule.owner);
                List<NodeTree.Node> matches = suspended ? Collections.emptyList() : rule.selector.find(tree);
                if (rule.avatars != null) {
                    rule.avatars.update(tree, matches, events);
                    continue;
                }
                if (rule.fitScroll) {
                    if (matches.size() == 1 && maxHeight >= 0 && "scroll".equals(matches.get(0).type)) {
                        NodeTree.Node node = matches.get(0);
                        if (fitted == null) fitted = new HashSet<>();
                        fitted.add(node.id);
                        Double limit = scrollViewport.limit(node.id);
                        if (limit != null) {
                            double cap = Math.min(limit, node.decimal(maxHeight, Float.POSITIVE_INFINITY));
                            patches.computeIfAbsent(node.id, ignored -> new LinkedHashMap<>()).put(maxHeight, cap);
                        }
                    }
                    continue;
                }
                if (!suspended && matches.isEmpty() && missing != null) {
                    String target = rule.selector.unresolved(tree);
                    if (target != null) missing.accept(rule.owner, target);
                }
                if (rule.childLimit != null) {
                    if (!matches.isEmpty()) {
                        if (childLimits == null) childLimits = new LinkedHashMap<>();
                        childLimits.put(rule.childLimit, matches);
                    }
                    continue;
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
                }
                if (rule.element != null)
                    insertions.put(rule, rule.replace && matches.size() != 1 ? Collections.emptyList() : matches);
            }
            values.hiddenSources = hidden;
            for (Map.Entry<Rule, List<NodeTree.Node>> entry : insertions.entrySet()) {
                Rule rule = entry.getKey();
                Set<Integer> live = new HashSet<>();
                for (NodeTree.Node node : entry.getValue()) append(rule, node, live, lists, hidden, ops);
                rule.copies.entrySet().removeIf(copy -> {
                    if (live.contains(copy.getKey())) return false;
                    retired.add(copy.getValue());
                    return true;
                });
            }
            fittedScrolls = fitted == null ? Collections.emptySet() : fitted;
            applyPatches(patches, slides, ops);
            if (childLimits != null) applyChildLimits(childLimits, lists, hidden);
            applyLists(lists, hidden, ops);
            for (Templates.Copy copy : retired) templates.delete(copy, ops);
            retired.clear();
            if (!ops.isEmpty()) batch.append(ops);
        } finally {
            values.hiddenSources = Collections.emptySet();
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

    private void applyChildLimits(Map<ChildLimit, List<NodeTree.Node>> limits, Map<Integer, List<Integer>> lists,
            Set<Integer> hidden) {
        List<NodeTree.Node> collapsed = new ArrayList<>();
        for (Map.Entry<ChildLimit, List<NodeTree.Node>> entry : limits.entrySet()) {
            ChildLimit limit = entry.getKey();
            List<NodeTree.Node> sources = limit.source.find(tree);
            if (sources.size() != 1) continue;
            NodeTree.Node source = sources.get(0);
            int count = lists.getOrDefault(source.id, Collections.emptyList()).size();
            for (int child : source.children) {
                NodeTree.Node candidate = tree.get(child);
                if (!hidden.contains(child) && (limit.childType.isEmpty()
                        || (candidate != null && limit.childType.equals(candidate.type)))) count++;
            }
            if (count <= limit.maximum) collapsed.addAll(entry.getValue());
        }
        for (NodeTree.Node node : collapsed) {
            if (node.parent == 0) continue;
            lists.computeIfAbsent(node.parent, ignored -> new ArrayList<>());
            hidden.add(node.id);
        }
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

    private void append(Rule rule, NodeTree.Node node, Set<Integer> live, Map<Integer, List<Integer>> lists,
            Set<Integer> hidden, OpWriter ops) {
        Templates.Element element = rule.element;
        int parent = element.sibling ? node.parent : node.id;
        if (tree.get(parent) == null || !element.ready(node)) return;
        NodeTree.Node source;
        if (rule.replace) {
            List<NodeTree.Node> sources = element.template.find(tree);
            if (sources.size() != 1 || sources.get(0).parent == 0) return;
            source = sources.get(0);
        } else {
            source = templates.source(element, node);
        }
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
        if (rule.replace) {
            lists.computeIfAbsent(source.parent, ignored -> new ArrayList<>());
            hidden.add(source.id);
        }
    }
}
