package app.sabicord.bridge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The guest's structure before Sabicord's edits. The op hook and cross-thread readers share this lock. */
public final class NodeTree implements OpVisitor {
    public static final class Property {
        public final int tag;
        final byte[] value;

        Property(int tag, byte[] value) {
            this.tag = tag;
            this.value = value;
        }

        public String string() {
            return tag == 6 && value != null ? OpWalker.readString(value, 0) : null;
        }

        public int integer(int fallback) {
            if (value == null) return fallback;
            if (tag == 3) return OpWalker.readI32(value, 0);
            return tag == 4 ? (int) OpWalker.readI64(value, 0) : fallback;
        }

        public float decimal(float fallback) {
            return tag == 5 && value != null ? (float) Double.longBitsToDouble(OpWalker.readI64(value, 0)) : fallback;
        }

        public boolean nonEmptyString() {
            return tag == 6 && value != null && OpWalker.readI32(value, 0) > 0;
        }

        public List<Float> rect() {
            if (tag != 9 || value == null) return null;
            List<Float> rect = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) rect.add(Float.intBitsToFloat(OpWalker.readI32(value, i * 4)));
            return rect;
        }
    }

    public static final class Node {
        public final int id;
        public final String type;
        public final Map<Integer, Property> props = new HashMap<>();
        public int parent;
        public int[] children = new int[0];
        public String semanticId;

        Node(int id, String type) {
            this.id = id;
            this.type = type;
        }

        public String string(int key) {
            Property prop = props.get(key);
            return prop == null ? null : prop.string();
        }

        public int integer(int key, int fallback) {
            Property prop = props.get(key);
            return prop == null ? fallback : prop.integer(fallback);
        }

        public float decimal(int key, float fallback) {
            Property prop = props.get(key);
            return prop == null ? fallback : prop.decimal(fallback);
        }
    }

    private final int semanticKey;
    private final PropTable props;
    private final int[] observedTags;
    private final Map<Integer, Node> nodes = new HashMap<>();
    private final Map<String, Set<Integer>> selectors = new HashMap<>();
    private final Map<String, Set<Integer>> families = new HashMap<>();
    private int root;
    private int cursor;

    public NodeTree(PropTable props) {
        this.props = props;
        semanticKey = props.id("accessibilityId");
        observedTags = new int[props.size()];
    }

    public int propertyId(String name) { return props.id(name); }

    public Node get(int id) { return nodes.get(id); }

    public Node root() { return get(root); }

    public List<Node> nodes() { return new ArrayList<>(nodes.values()); }

    public int observedTags(int key) { return observedTags[key]; }

    public List<Node> find(String selector) {
        return find(selector, false);
    }

    public List<Node> find(String selector, boolean family) {
        List<Node> matches = new ArrayList<>();
        Set<Integer> ids = (family ? families : selectors).get(selector);
        if (ids != null) for (int id : ids) matches.add(nodes.get(id));
        return matches;
    }

    @Override
    public void create(int id, String type, int start) {
        nodes.put(id, new Node(id, type));
    }

    @Override
    public void valueEnd(Batch batch, int id, int key, int tag, int at, int end, boolean portable) {
        if (key >= 0 && key < observedTags.length) observedTags[key] |= 1 << tag;
        Node node = get(id);
        if (node == null) return;
        // Keep a tag for tooling even when a value depends on the current batch's list table.
        Property prop = new Property(tag, portable ? Arrays.copyOfRange(batch.bytes(), at, end) : null);
        node.props.put(key, prop);
        if (key != semanticKey) return;
        String semantic = prop.string();
        if (java.util.Objects.equals(semantic, node.semanticId)) return;
        unindex(node);
        node.semanticId = semantic;
        if (semantic != null) {
            selectors.computeIfAbsent(semantic, ignored -> new LinkedHashSet<>()).add(id);
            int colon = semantic.indexOf(':');
            if (colon > 0 && colon < semantic.length() - 1) {
                families.computeIfAbsent(semantic.substring(0, colon), ignored -> new LinkedHashSet<>()).add(id);
            }
        }
    }

    @Override
    public void children(int parentId, int[] ids) {
        Node parent = get(parentId);
        if (parent == null) return;
        for (int id : parent.children) {
            Node child = get(id);
            if (child != null && child.parent == parentId) child.parent = 0;
        }
        parent.children = ids;
        for (int id : ids) {
            Node child = get(id);
            if (child != null) child.parent = parentId;
        }
    }

    @Override
    public void childEditsStart(int parent, int at) { cursor = 0; }

    @Override
    public void childEdit(int parentId, int keep, int delete, int[] inserted) {
        Node parent = get(parentId);
        if (parent == null) return;
        int[] before = parent.children;
        if (keep > before.length - cursor || delete > before.length - cursor - keep) return;
        int start = cursor + keep;
        int end = start + delete;
        int[] after = Arrays.copyOf(before, before.length - delete + inserted.length);
        System.arraycopy(inserted, 0, after, start, inserted.length);
        System.arraycopy(before, end, after, start + inserted.length, before.length - end);
        for (int i = start; i < end; i++) {
            Node child = get(before[i]);
            if (child != null && child.parent == parentId) child.parent = 0;
        }
        for (int id : inserted) {
            Node child = get(id);
            if (child != null) child.parent = parentId;
        }
        parent.children = after;
        cursor = start + inserted.length;
    }

    @Override
    public void deleted(int[] ids) {
        for (int id : ids) {
            Node node = nodes.remove(id);
            if (node == null) continue;
            unindex(node);
            for (int childId : node.children) {
                Node child = get(childId);
                if (child != null && child.parent == id) child.parent = 0;
            }
        }
    }

    @Override
    public void root(int id) { root = id; }

    private void unindex(Node node) {
        if (node.semanticId == null) return;
        removeIndex(selectors, node.semanticId, node.id);
        int colon = node.semanticId.indexOf(':');
        if (colon > 0) removeIndex(families, node.semanticId.substring(0, colon), node.id);
    }

    private static void removeIndex(Map<String, Set<Integer>> index, String key, int id) {
        Set<Integer> ids = index.get(key);
        if (ids == null) return;
        ids.remove(id);
        if (ids.isEmpty()) index.remove(key);
    }
}
