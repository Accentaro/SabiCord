package app.sabicord.plugins;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;
import app.sabicord.bridge.TreeSelector;

/** Resolves declarative values from the guest tree before encoding host props. */
final class RuleValues {
    private static final class ColorValue {
        final long argb;

        ColorValue(long argb) { this.argb = argb; }
    }
    interface Value {
        Object read(NodeTree.Node node, int key);
    }

    private static final Object UNCHANGED = new Object();

    private final NodeTree tree;
    private final PropTable props;
    Set<Integer> hiddenSources = Collections.emptySet();

    RuleValues(NodeTree tree, PropTable props) {
        this.tree = tree;
        this.props = props;
    }

    Map<Integer, Value> compile(JSONObject data) {
        Map<Integer, Value> result = new LinkedHashMap<>();
        if (data != null) data.keys().forEachRemaining(name -> result.put(key(name), value(data.opt(name))));
        return result;
    }

    Map<Integer, Value> copyColor(JSONObject data) {
        if (data == null) throw new IllegalArgumentException("expected a color source");
        TreeSelector source = new TreeSelector(data.opt("from"));
        JSONArray checks = data.optJSONArray("whenPresent");
        if (checks != null && checks.length() > 8) throw new IllegalArgumentException("too many required properties");
        int[] required = new int[checks == null ? 0 : checks.length()];
        for (int i = 0; i < required.length; i++) required[i] = key(checks.optString(i));
        int color = key("color");
        return java.util.Collections.singletonMap(color, (node, ignored) -> {
            NodeTree.Property target = node.props.get(color);
            if (target == null || (target.tag != 3 && target.tag != 4)) return UNCHANGED;
            for (int property : required) if (!node.props.containsKey(property)) return UNCHANGED;
            List<NodeTree.Node> matches = source.find(tree);
            if (matches.size() != 1) return UNCHANGED;
            NodeTree.Property original = matches.get(0).props.get(color);
            if (original == null || original.tag != target.tag) return UNCHANGED;
            int value = original.integer(0);
            return value == target.integer(0) ? UNCHANGED : value & 0xffffffffL;
        });
    }

    Map<Integer, Value> compileText(JSONObject data) {
        Map<Integer, Value> result = new LinkedHashMap<>();
        if (data == null) throw new IllegalArgumentException("expected display text properties");
        data.keys().forEachRemaining(name -> {
            if (!"text".equals(name) && !"accessibilityLabel".equals(name) && !"placeholder".equals(name)) {
                throw new IllegalArgumentException("expected a display text property");
            }
            JSONObject plan = data.optJSONObject(name);
            if (plan == null) throw new IllegalArgumentException("expected a text rewrite");
            result.put(key(name), rewriteText(plan));
        });
        return result;
    }

    private Value rewriteText(JSONObject plan) {
        DisplayText rewrite = new DisplayText(plan.optString("removeLeading", "[]"),
                plan.optString("removeContaining", "[]"), plan.optString("trim", "[]"));
        JSONObject source = plan.optJSONObject("source");
        if (source == null) return (node, key) -> {
            String text = node.string(key);
            if (text == null) return UNCHANGED;
            String replacement = rewrite.remove(text);
            return text.equals(replacement) ? UNCHANGED : replacement;
        };
        TreeSelector selector = source.has("selector") ? new TreeSelector(source.opt("selector")) : null;
        int[] path = TreeSelector.readPath(source.optJSONArray("path"));
        int textKey = key("text");
        String at = source.optString("at");
        if (!("prefix".equals(at) || "suffix".equals(at))) throw new IllegalArgumentException("invalid label position");
        boolean prefix = at.equals("prefix");
        boolean allowInterior = source.optBoolean("allowInterior");
        return (node, key) -> {
            String label = node.string(key);
            if (label == null) return UNCHANGED;
            NodeTree.Node title;
            if (selector == null) title = TreeSelector.descend(tree, node, path);
            else {
                List<NodeTree.Node> sources = selector.find(tree);
                title = sources.size() == 1 ? sources.get(0) : null;
            }
            String name = title == null || !"text".equals(title.type) ? null : title.string(textKey);
            if (name == null || name.isEmpty()) return UNCHANGED;
            int offset = -1;
            if (prefix && label.startsWith(name)) offset = 0;
            else if (!prefix && label.endsWith(name)) offset = label.length() - name.length();
            else if (allowInterior) {
                int match = label.indexOf(name);
                if (match == label.lastIndexOf(name)) offset = match;
            }
            if (offset < 0) return UNCHANGED;
            String replacement = rewrite.remove(name);
            if (name.equals(replacement)) return UNCHANGED;
            return label.substring(0, offset) + replacement + label.substring(offset + name.length());
        };
    }

    int key(String name) {
        int key = props.id(name);
        if (key < 0) throw new IllegalArgumentException("unknown property: " + name);
        return key;
    }

    Value value(Object input) {
        if (input == JSONObject.NULL || input instanceof String || input instanceof Boolean || input instanceof Number) {
            return (node, key) -> input;
        }
        if (input instanceof JSONArray) {
            JSONArray array = (JSONArray) input;
            if (array.length() != 4) throw new IllegalArgumentException("expected four rect coordinates");
            List<Float> rect = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) {
                float coordinate = (float) array.optDouble(i);
                if (!Float.isFinite(coordinate)) throw new IllegalArgumentException("invalid rect coordinate");
                rect.add(coordinate);
            }
            return (node, key) -> rect;
        }
        if (!(input instanceof JSONObject)) throw new IllegalArgumentException("invalid UI value");
        JSONObject object = (JSONObject) input;
        if (object.has("$argb")) {
            ColorValue color = new ColorValue(object.optLong("$argb") & 0xffffffffL);
            return (node, key) -> color;
        }
        if (object.has("from")) return reference(object);
        if (object.has("when")) {
            Value test = value(object.opt("when"));
            Value yes = value(object.opt("then"));
            Value no = value(object.opt("else"));
            return (node, key) -> (present(test.read(node, key)) ? yes : no).read(node, key);
        }
        if (object.has("offsetLeft")) {
            Value offset = value(object.opt("offsetLeft"));
            return (node, key) -> {
                NodeTree.Property original = node == null ? null : node.props.get(key);
                List<Float> rect = original == null ? null : original.rect();
                if (rect == null) return JSONObject.NULL;
                Object resolved = offset.read(node, key);
                if (!(resolved instanceof Number)) return JSONObject.NULL;
                float left = ((Number) resolved).floatValue();
                rect.set(0, rect.get(0) + left);
                return rect;
            };
        }
        throw new IllegalArgumentException("unknown UI value expression");
    }

    private Value reference(JSONObject object) {
        TreeSelector selector = new TreeSelector(object.opt("from"));
        int key = key(object.optString("prop"));
        if (object.optBoolean("nonEmpty")) {
            return (ignoredNode, ignoredKey) -> {
                for (NodeTree.Node node : selector.find(tree)) {
                    NodeTree.Property property = node.props.get(key);
                    if (property != null && property.nonEmptyString()) return true;
                }
                return false;
            };
        }
        // Expose structural asset sources to the renderer. Text input only supports the presence test above.
        if (key != props.id("uri")) throw new IllegalArgumentException("expected a URI source");
        String prefix = object.optString("startsWith");
        String part = object.optString("includes");
        String excluded = object.optString("excludes");
        boolean descendants = object.optBoolean("descendants");
        boolean visibleOnly = object.optBoolean("visibleOnly");
        return (ignoredNode, ignoredKey) -> {
            ArrayDeque<NodeTree.Node> queue = new ArrayDeque<>(selector.find(tree));
            int remaining = 64;
            while (!queue.isEmpty() && remaining-- > 0) {
                NodeTree.Node node = queue.removeFirst();
                if (visibleOnly && hiddenSources.contains(node.id)) continue;
                String uri = node.string(key);
                if (uri != null && uri.startsWith(prefix) && uri.contains(part)
                        && (excluded.isEmpty() || !uri.contains(excluded))) return uri;
                if (descendants) for (int id : node.children) {
                    NodeTree.Node child = tree.get(id);
                    if (child != null) queue.addLast(child);
                }
            }
            return JSONObject.NULL;
        };
    }

    static boolean present(Object value) {
        return value != null && value != JSONObject.NULL && !Boolean.FALSE.equals(value) && !"".equals(value);
    }

    static Map<Integer, Object> resolve(Map<Integer, Value> values, NodeTree.Node node) {
        Map<Integer, Object> result = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            Object resolved = value.read(node, key);
            if (resolved != UNCHANGED) result.put(key, resolved);
        });
        return result;
    }

    static void encode(Props values, Map<Integer, Object> patch, NodeTree.Node node) {
        patch.forEach((key, value) -> {
            NodeTree.Property original = node == null ? null : node.props.get(key);
            if (value == JSONObject.NULL) values.set(key, null);
            else if (value instanceof String) values.setString(key, (String) value);
            else if (value instanceof Boolean) values.setBoolean(key, (Boolean) value);
            else if (value instanceof ColorValue) {
                long color = ((ColorValue) value).argb;
                values.setInteger(key, color, color >>> 24 == 255 ? 4 : 3);
            }
            else if (value instanceof List<?>) {
                List<?> rect = (List<?>) value;
                values.setRect(key, (Float) rect.get(0), (Float) rect.get(1), (Float) rect.get(2), (Float) rect.get(3));
            } else {
                Number number = (Number) value;
                if (original != null && (original.tag == 3 || original.tag == 4)) values.setInteger(key, number.longValue(), original.tag);
                else values.setDouble(key, number.doubleValue());
            }
        });
    }
}
