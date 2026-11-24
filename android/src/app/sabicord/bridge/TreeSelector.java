package app.sabicord.bridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A semantic anchor and a path relative to it. */
public final class TreeSelector {
    private final String semantic;
    private final String type;
    private final int parents;
    private final int[] path;

    public TreeSelector(Object selector) {
        if (selector instanceof String) {
            semantic = (String) selector;
            type = "";
            parents = 0;
            path = new int[0];
        } else if (selector instanceof JSONObject) {
            JSONObject object = (JSONObject) selector;
            semantic = object.optString("id");
            type = object.optString("type");
            parents = object.optInt("parents");
            JSONArray children = object.optJSONArray("path");
            path = new int[children == null ? 0 : children.length()];
            for (int i = 0; i < path.length; i++) {
                path[i] = children.optInt(i, -1);
                if (path[i] < 0) throw new IllegalArgumentException("invalid child path");
            }
        } else {
            throw new IllegalArgumentException("invalid UI selector");
        }
        if (semantic.isEmpty() || parents < 0 || parents > 32 || path.length > 32) {
            throw new IllegalArgumentException("invalid UI selector");
        }
    }

    public List<NodeTree.Node> find(NodeTree tree) {
        List<NodeTree.Node> nodes = tree.find(semantic);
        if (parents == 0 && path.length == 0 && type.isEmpty()) return nodes;
        List<NodeTree.Node> result = new ArrayList<>();
        for (NodeTree.Node node : nodes) {
            for (int i = 0; node != null && i < parents; i++) node = tree.get(node.parent);
            node = descend(tree, node, path);
            if (node != null && (type.isEmpty() || type.equals(node.type)) && !result.contains(node)) result.add(node);
        }
        return result;
    }

    public String unresolved(NodeTree tree) {
        if (tree.find(semantic).isEmpty()) return null;
        return semantic + (parents == 0 ? "" : " up " + parents) + (path.length == 0 ? "" : " " + Arrays.toString(path));
    }

    public static NodeTree.Node descend(NodeTree tree, NodeTree.Node node, int[] path) {
        for (int child : path) {
            if (node == null || child < 0 || child >= node.children.length) return null;
            node = tree.get(node.children[child]);
        }
        return node;
    }
}
