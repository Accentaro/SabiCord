package app.sabicord.plugins;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;
import app.sabicord.bridge.TreeSelector;
import app.sabicord.settings.OwnedControls;

/** Compiles elements and clones live guest templates into the module's node ID range. */
final class Templates {
    private static final int FIRST_ID = 0x58000000, LAST_ID = 0x5bffffff;
    private static final Set<String> TYPES = new HashSet<>(Arrays.asList("view", "text", "stack", "image"));

    static final class Element {
        final String type, icon, label, semanticId, text;
        final boolean cloneAnchor, sibling;
        final TreeSelector template;
        final List<Element> children = new ArrayList<>();
        final Map<Integer, RuleValues.Value> props;
        final Map<String, Integer> handlers = new LinkedHashMap<>();
        final RuleValues.Value required, visible;
        final Motion.Timing timing;
        final JSONObject control;

        Element(JSONObject descriptor, RuleValues values) {
            type = descriptor.optString("type");
            cloneAnchor = descriptor.optBoolean("clone");
            sibling = cloneAnchor || descriptor.optBoolean("sibling");
            template = descriptor.has("template") ? new TreeSelector(descriptor.opt("template")) : null;
            if (!cloneAnchor && template == null && !TYPES.contains(type)) throw new IllegalArgumentException("unknown UI element");
            icon = descriptor.optString("icon");
            label = descriptor.optString("label");
            text = descriptor.optString("replaceText");
            semanticId = descriptor.optString("id");
            if (!semanticId.isEmpty() && !semanticId.startsWith("sabicord.")) throw new IllegalArgumentException("expected a Sabicord node ID");
            props = values.compile(descriptor.optJSONObject("props"));
            JSONObject on = descriptor.optJSONObject("on");
            if (on != null) on.keys().forEachRemaining(event -> handlers.put(event, on.optInt(event)));
            JSONArray childList = descriptor.optJSONArray("children");
            if (childList != null) for (int i = 0; i < childList.length(); i++) {
                children.add(new Element(childList.optJSONObject(i), values));
            }
            required = descriptor.has("required") ? values.value(descriptor.opt("required")) : null;
            visible = descriptor.has("visible") ? values.value(descriptor.opt("visible")) : null;
            JSONObject motion = descriptor.optJSONObject("motion");
            timing = visible == null ? null : new Motion.Timing(motion == null ? new JSONObject() : motion);
            control = descriptor.optJSONObject("control");
        }

        boolean ready(NodeTree.Node anchor) { return required == null || RuleValues.present(required.read(anchor, 0)); }
    }

    static final class Copy {
        final List<Integer> ids = new ArrayList<>();
        final List<Part> parts = new ArrayList<>();
        final int parent, template;

        Copy(int parent, int template) {
            this.parent = parent;
            this.template = template;
        }
    }

    private static final class Part {
        final int id;
        final Element element;
        final NodeTree.Node source;
        Map<Integer, Object> values;

        Part(int id, Element element, NodeTree.Node source, Map<Integer, Object> values) {
            this.id = id;
            this.element = element;
            this.source = source;
            this.values = values;
        }
    }

    private final NodeTree tree;
    private final PropTable props;
    private final Events events;
    private final Motion motion;
    private final OwnedControls controls;
    private final int semantic, label, uri, on, text;
    private final Set<Integer> omitted;
    private int nextNode = FIRST_ID;

    Templates(NodeTree tree, PropTable props, Events events, Motion motion, OwnedControls controls, Set<Integer> omitted) {
        this.tree = tree;
        this.props = props;
        this.events = events;
        this.motion = motion;
        this.controls = controls;
        this.omitted = omitted;
        semantic = props.id("accessibilityId");
        label = props.id("accessibilityLabel");
        uri = props.id("uri");
        on = props.id("on");
        text = props.id("text");
    }

    NodeTree.Node source(Element element, NodeTree.Node anchor) {
        if (element.cloneAnchor) return anchor;
        if (element.template == null) return null;
        List<NodeTree.Node> matches = element.template.find(tree);
        return matches.isEmpty() ? null : matches.get(matches.size() - 1);
    }

    Copy create(Element element, int parent, NodeTree.Node source, OpWriter ops) {
        if (source != null && !complete(source, new HashSet<>())) return null;
        Copy copy = new Copy(parent, source == null ? 0 : source.id);
        if (source == null) create(element, copy, ops);
        else clone(source, copy, ops, element, new boolean[2], element.icon, element.text);
        return copy;
    }

    void refresh(Copy copy, OpWriter ops) {
        for (Part part : copy.parts) {
            Map<Integer, Object> next = RuleValues.resolve(part.element.props, part.source);
            if (!next.equals(part.values)) {
                Props props = new Props();
                RuleValues.encode(props, next, part.source);
                ops.update(part.id, props);
                part.values = next;
            }
            visibility(part);
        }
    }

    void delete(Copy copy, OpWriter ops) {
        ops.delete(copy.ids.stream().mapToInt(Integer::intValue).toArray());
        for (int id : copy.ids) {
            events.release(id);
            motion.remove(id);
            controls.remove(id);
        }
    }

    private int create(Element element, Copy copy, OpWriter ops) {
        int id = createNode(element.type, element, null, new Props(), copy, ops);
        if (!element.children.isEmpty()) {
            List<Integer> children = new ArrayList<>();
            for (Element child : element.children) {
                NodeTree.Node source = source(child, null);
                if (!child.ready(source)) continue;
                if (child.template == null && !child.cloneAnchor) children.add(create(child, copy, ops));
                else if (source != null && complete(source, new HashSet<>())) {
                    children.add(clone(source, copy, ops, child, new boolean[2], child.icon, child.text));
                }
            }
            ops.children(id, children.stream().mapToInt(Integer::intValue).toArray());
        }
        return id;
    }

    private int clone(NodeTree.Node source, Copy copy, OpWriter ops, Element root, boolean[] changed, String icon, String labelText) {
        Props values = new Props();
        source.props.forEach((key, property) -> {
            if (!omitted.contains(key)) values.set(key, property);
        });
        if (!changed[0] && "image".equals(source.type) && !icon.isEmpty()) {
            values.setString(uri, icon);
            changed[0] = true;
        }
        if (!changed[1] && "text".equals(source.type) && !labelText.isEmpty()) {
            values.setString(text, labelText);
            changed[1] = true;
        }
        int id = createNode(source.type, root, source, values, copy, ops);
        if (root != null && "you_bar_notifications_button".equals(source.semanticId)) {
            motion.inheritBackground(id, source.id);
        }
        if (source.children.length != 0 && (root == null || root.control == null)) {
            int[] children = new int[source.children.length];
            for (int i = 0; i < children.length; i++) {
                children[i] = clone(tree.get(source.children[i]), copy, ops, null, changed, icon, labelText);
            }
            ops.children(id, children);
        }
        return id;
    }

    private int createNode(String type, Element element, NodeTree.Node source, Props values, Copy copy, OpWriter ops) {
        if (nextNode > LAST_ID) throw new IllegalStateException("injected node range exhausted");
        int id = nextNode++;
        copy.ids.add(id);
        Map<Integer, Integer> callbacks = new HashMap<>();
        if (element != null) {
            Map<Integer, Object> overrides = RuleValues.resolve(element.props, source);
            RuleValues.encode(values, overrides, source);
            values.setString(semantic, element.semanticId.isEmpty() ? "sabicord.node." + id : element.semanticId);
            if (!element.label.isEmpty()) values.setString(label, element.label);
            if (!element.handlers.isEmpty()) {
                values.setStringArray(on, element.handlers.keySet());
                element.handlers.forEach((name, callback) -> callbacks.put(props.id(name), callback));
            }
            if (!element.props.isEmpty() || element.visible != null) {
                Part part = new Part(id, element, source, overrides);
                copy.parts.add(part);
                visibility(part);
            }
            if (element.control != null) controls.register(id, element.control);
        }
        events.own(id, callbacks);
        ops.create(id, type, values);
        return id;
    }

    private void visibility(Part part) {
        if (part.element.visible != null) {
            motion.set(part.id, RuleValues.present(part.element.visible.read(part.source, 0)), part.element.timing);
        }
    }

    private boolean complete(NodeTree.Node node, Set<Integer> visited) {
        if (node == null || !visited.add(node.id)) return false;
        for (int child : node.children) if (!complete(tree.get(child), visited)) return false;
        return true;
    }
}
