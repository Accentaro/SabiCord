package app.sabicord.bridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A semantic anchor and a path relative to it. */
public final class TreeSelector {
    private static final List<String> DESCENDANT_PROPERTIES =
            Arrays.asList("uri", "accessibilityId", "accessibilityLabel", "text", "timeline", "placeholder", "accessibilitySelected");
    private final String semantic;
    private final TreeSelector scope;
    private final List<TreeSelector> alternatives;
    private final boolean family;
    private final String type;
    private final int parents;
    private final int[] path;
    private final int[] requirePath;
    private final boolean previousSibling;
    private final String within;
    private final Boolean selected;
    private final Descendant descendant;
    private final int childrenFrom;
    private final List<String> fallbackIds;

    private static final class Descendant {
        final String property, value, type;
        final int parents;
        final boolean fragment;
        final String[] rowProps, leadingTextProps;

        Descendant(JSONObject json) {
            property = json.optString("prop");
            fragment = json.has("includes");
            value = json.optString(fragment ? "includes" : "value");
            type = json.optString("type");
            parents = json.optInt("parents");
            rowProps = propertyNames(json.optJSONArray("withProps"));
            leadingTextProps = propertyNames(json.optJSONArray("leadingTextProps"));
            if (rowProps.length != 0) {
                if (!"view".equals(type) || leadingTextProps.length == 0 || !property.isEmpty() || parents != 0)
                    throw new IllegalArgumentException("invalid text row query");
                return;
            }
            if (!DESCENDANT_PROPERTIES.contains(property)
                    || (fragment && (!("uri".equals(property) || "placeholder".equals(property)) || json.has("value")))
                    || ("accessibilitySelected".equals(property) && !"true".equals(value) && !"false".equals(value))
                    || ("timeline".equals(property) ? !"present".equals(value) : value.isEmpty())
                    || parents < 0 || parents > 8) {
                throw new IllegalArgumentException("invalid descendant query");
            }
        }

        private static String[] propertyNames(JSONArray names) {
            if (names == null) return new String[0];
            if (names.length() == 0 || names.length() > 12) throw new IllegalArgumentException("invalid property list");
            String[] result = new String[names.length()];
            for (int i = 0; i < result.length; i++) result[i] = names.optString(i);
            return result;
        }

        private static boolean hasProps(NodeTree tree, NodeTree.Node node, String[] names) {
            for (String name : names) if (!node.props.containsKey(tree.propertyId(name))) return false;
            return true;
        }

        boolean isTextRow(NodeTree tree, NodeTree.Node row) {
            if (!type.equals(row.type) || row.children.length == 0 || !hasProps(tree, row, rowProps)) return false;
            NodeTree.Node first = tree.get(row.children[0]);
            // Phoenix can wrap styled display text in a single-child accessibility view.
            for (int depth = 0; depth < 12 && first != null && "view".equals(first.type) && first.children.length == 1; depth++)
                first = tree.get(first.children[0]);
            return first != null && "text".equals(first.type) && hasProps(tree, first, leadingTextProps);
        }

        boolean matches(String text) {
            return fragment ? text != null && text.contains(value) : value.equals(text);
        }
    }

    public TreeSelector(Object selector) {
        this(selector, 0);
    }

    private TreeSelector(Object selector, int depth) {
        if (depth > 3) throw new IllegalArgumentException("too many selector scopes");
        if (selector instanceof String) {
            semantic = (String) selector;
            scope = null;
            alternatives = java.util.Collections.emptyList();
            family = false;
            type = "";
            parents = 0;
            path = new int[0];
            requirePath = new int[0];
            previousSibling = false;
            within = "";
            selected = null;
            descendant = null;
            childrenFrom = -1;
            fallbackIds = java.util.Collections.emptyList();
        } else if (selector instanceof JSONObject) {
            JSONObject object = (JSONObject) selector;
            semantic = object.optString("id");
            scope = object.has("scope") ? new TreeSelector(object.opt("scope"), depth + 1) : null;
            alternatives = new ArrayList<>();
            if (object.has("alternatives")) {
                JSONArray candidates = object.optJSONArray("alternatives");
                if (candidates == null || candidates.length() < 2 || candidates.length() > 8) {
                    throw new IllegalArgumentException("expected two to eight alternative selectors");
                }
                for (int i = 0; i < candidates.length(); i++) {
                    alternatives.add(new TreeSelector(candidates.opt(i), depth + 1));
                }
            }
            family = object.optBoolean("family");
            type = object.optString("type");
            parents = object.optInt("parents");
            path = readPath(object.optJSONArray("path"));
            requirePath = readPath(object.optJSONArray("requirePath"));
            previousSibling = object.optBoolean("previousSibling");
            within = object.optString("within");
            Object selection = object.opt("selected");
            if (selection != null && !(selection instanceof Boolean)) throw new IllegalArgumentException("invalid selected state");
            selected = (Boolean) selection;
            JSONObject query = object.optJSONObject("descendant");
            descendant = query == null ? null : new Descendant(query);
            childrenFrom = object.optInt("childrenFrom", -1);
            if (object.has("childrenFrom") && childrenFrom < 0) throw new IllegalArgumentException("invalid first child");
            fallbackIds = new ArrayList<>();
            JSONArray alternatives = object.optJSONArray("fallbackIds");
            if (alternatives != null) {
                if (alternatives.length() > 8) throw new IllegalArgumentException("too many fallback ids");
                for (int i = 0; i < alternatives.length(); i++) {
                    String id = alternatives.optString(i);
                    if (id.isEmpty() || (family && id.contains(":"))) throw new IllegalArgumentException("invalid fallback id");
                    fallbackIds.add(id);
                }
            }
        } else {
            throw new IllegalArgumentException("invalid UI selector");
        }
        int origins = (semantic.isEmpty() ? 0 : 1) + (scope == null ? 0 : 1) + (alternatives.isEmpty() ? 0 : 1);
        if (origins != 1 || (family && semantic.contains(":"))
                || (semantic.isEmpty() && (family || !fallbackIds.isEmpty())) || parents < 0 || parents > 32) {
            throw new IllegalArgumentException("invalid UI selector");
        }
    }

    public List<NodeTree.Node> find(NodeTree tree) {
        List<NodeTree.Node> nodes = anchors(tree);
        if (parents == 0 && path.length == 0 && requirePath.length == 0 && !previousSibling
                && type.isEmpty() && descendant == null && within.isEmpty() && selected == null && childrenFrom < 0) return nodes;
        List<NodeTree.Node> result = new ArrayList<>();
        int selectionProp = selected == null ? -1 : tree.propertyId("accessibilitySelected");
        for (NodeTree.Node node : nodes) {
            if (!within.isEmpty() && !hasAncestor(tree, node)) continue;
            if (selected != null && !matchesSelection(node, selectionProp, selected)) continue;
            if (requirePath.length != 0 && descend(tree, node, requirePath) == null) continue;
            for (int i = 0; node != null && i < parents; i++) node = tree.get(node.parent);
            node = descend(tree, node, path);
            if (previousSibling) node = previousSibling(tree, node);
            if (node == null || (!type.isEmpty() && !type.equals(node.type))) continue;
            if (descendant == null) {
                if (!result.contains(node)) result.add(node);
            } else {
                findDescendant(tree, node, tree.propertyId(descendant.property), 0, result);
            }
        }
        if (childrenFrom < 0) return result;
        List<NodeTree.Node> children = new ArrayList<>();
        for (NodeTree.Node parent : result) {
            for (int i = childrenFrom; i < parent.children.length; i++) {
                NodeTree.Node child = tree.get(parent.children[i]);
                if (child != null && !children.contains(child)) children.add(child);
            }
        }
        return children;
    }

    private boolean hasAncestor(NodeTree tree, NodeTree.Node node) {
        for (int depth = 0; node != null && depth < 32; depth++) {
            node = tree.get(node.parent);
            if (node != null && within.equals(node.semanticId)) return true;
        }
        return false;
    }

    public static int[] readPath(JSONArray children) {
        if (children == null) return new int[0];
        if (children.length() > 32) throw new IllegalArgumentException("child path too long");
        int[] path = new int[children.length()];
        for (int i = 0; i < path.length; i++) {
            path[i] = children.optInt(i, -1);
            if (path[i] < 0) throw new IllegalArgumentException("invalid child path");
        }
        return path;
    }

    private static NodeTree.Node previousSibling(NodeTree tree, NodeTree.Node node) {
        NodeTree.Node parent = node == null ? null : tree.get(node.parent);
        if (parent != null) for (int i = 1; i < parent.children.length; i++) {
            if (parent.children[i] == node.id) return tree.get(parent.children[i - 1]);
        }
        return null;
    }

    private static boolean matchesSelection(NodeTree.Node node, int property, boolean selected) {
        NodeTree.Property value = node.props.get(property);
        return value != null && value.tag == (selected ? 2 : 1);
    }

    private void findDescendant(NodeTree tree, NodeTree.Node node, int property, int depth, List<NodeTree.Node> result) {
        if (node == null || depth > 12) return;
        boolean matches = descendant.rowProps.length != 0 ? descendant.isTextRow(tree, node)
                : "timeline".equals(descendant.property)
                ? "image".equals(node.type) && node.props.containsKey(property)
                : "accessibilitySelected".equals(descendant.property)
                ? matchesSelection(node, property, "true".equals(descendant.value))
                : descendant.matches(node.string(property));
        if (depth >= descendant.parents && matches) {
            NodeTree.Node answer = node;
            for (int i = 0; answer != null && i < descendant.parents; i++) answer = tree.get(answer.parent);
            if (answer != null && (descendant.type.isEmpty() || descendant.type.equals(answer.type)) && !result.contains(answer)) {
                result.add(answer);
            }
        }
        for (int id : node.children) findDescendant(tree, tree.get(id), property, depth + 1, result);
    }

    public String unresolved(NodeTree tree) {
        if (scope != null || !alternatives.isEmpty() || descendant != null || !within.isEmpty()
                || selected != null || requirePath.length != 0 || childrenFrom >= 0) return null;
        if (anchors(tree).isEmpty()) return null;
        return semantic + (parents == 0 ? "" : " up " + parents) + (path.length == 0 ? "" : " " + Arrays.toString(path));
    }

    private List<NodeTree.Node> anchors(NodeTree tree) {
        if (!alternatives.isEmpty()) {
            NodeTree.Node match = null;
            for (TreeSelector candidate : alternatives) {
                for (NodeTree.Node node : candidate.find(tree)) {
                    if (match != null && node.id != match.id) return java.util.Collections.emptyList();
                    match = node;
                }
            }
            return match == null ? java.util.Collections.emptyList() : java.util.Collections.singletonList(match);
        }
        if (scope != null) {
            List<NodeTree.Node> matches = scope.find(tree);
            return matches.size() == 1 ? matches : java.util.Collections.emptyList();
        }
        List<NodeTree.Node> nodes = tree.find(semantic, family);
        for (String id : fallbackIds) {
            if (!nodes.isEmpty()) break;
            nodes = tree.find(id, family);
        }
        return nodes;
    }

    public static NodeTree.Node descend(NodeTree tree, NodeTree.Node node, int[] path) {
        for (int child : path) {
            if (node == null || child < 0 || child >= node.children.length) return null;
            node = tree.get(node.children[child]);
        }
        return node;
    }
}
