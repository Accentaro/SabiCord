package app.sabicord.plugins;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.sabicord.bridge.NodeTree;

/** Emit only changed visible identities, never image URLs or message contents. */
final class AvatarObserver {
    private static final Pattern AVATAR = Pattern.compile(
            "^https://(?:cdn\\.discordapp\\.com|media\\.discordapp\\.net)/(?:avatars/|guilds/[0-9]+/users/)([0-9]{15,20})/(?:avatars/)?[^/?]+");
    private final int callback, uri;
    // Phoenix replaces Property objects on writes. Scrolling reuses the same visible image properties across batches.
    private final Map<NodeTree.Property, String> parsed = new WeakHashMap<>();
    private Map<String, String> previous = new HashMap<>();

    AvatarObserver(int callback, int uri) {
        this.callback = callback;
        this.uri = uri;
    }

    void update(NodeTree tree, List<NodeTree.Node> anchors, Events events) {
        Map<String, String> users = new HashMap<>();
        for (NodeTree.Node anchor : anchors) {
            if (anchor.semanticId == null) continue;
            String user = avatar(tree, anchor, 0);
            if (user != null) users.put(anchor.semanticId, user);
        }
        if (users.equals(previous)) return;
        previous = users;
        events.deliver(callback, new JSONObject(users).toString());
    }

    private String avatar(NodeTree tree, NodeTree.Node node, int depth) {
        NodeTree.Property property = node.props.get(uri);
        if (property != null && "image".equals(node.type)) {
            String id = parsed.get(property);
            if (id == null) {
                String source = property.string();
                Matcher match = source == null ? null : AVATAR.matcher(source);
                id = match != null && match.find() ? match.group(1) : "";
                parsed.put(property, id);
            }
            if (!id.isEmpty()) return id;
        }
        if (depth < 8) for (int id : node.children) {
            NodeTree.Node child = tree.get(id);
            if (child == null) continue;
            String user = avatar(tree, child, depth + 1);
            if (user != null) return user;
        }
        return null;
    }
}
