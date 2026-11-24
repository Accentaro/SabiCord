package app.sabicord.plugins;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.TreeSelector;
import app.sabicord.themes.Files;

/** Opt-in development endpoint. Only structure and diagnostic counts leave the process. */
public final class DevBridge {
    private static final String OWNER = "@developer";
    private static final int REQUEST_LIMIT = 8 * 1024 * 1024;
    private static final int PATCH_TIMEOUT = 15_000;

    private final File root;
    private final NodeTree tree;
    private final PropTable props;
    private final Rules rules;
    private final Events events;
    private final PluginRuntime runtime;
    private final Diagnostics diagnostics;
    private final Handler main = new Handler(Looper.getMainLooper());

    public DevBridge(File root, NodeTree tree, PropTable props, Rules rules, Events events, PluginRuntime runtime, Diagnostics diagnostics) {
        this.root = root;
        this.tree = tree;
        this.props = props;
        this.rules = rules;
        this.events = events;
        this.runtime = runtime;
        this.diagnostics = diagnostics;
    }

    public void start() {
        File key = new File(root, "dev-bridge.key");
        if (!key.isFile()) return;
        Thread thread = new Thread(() -> serve(key), "sabicord-dev");
        thread.setDaemon(true);
        thread.start();
    }

    private void serve(File key) {
        try {
            byte[] secret = Files.readText(key).trim().getBytes(StandardCharsets.UTF_8);
            if (secret.length < 32) return;
            try (LocalServerSocket server = new LocalServerSocket("sabicord-dev")) {
                while (true) {
                    LocalSocket client = server.accept();
                    try (LocalSocket socket = client) {
                        if (!key.isFile()) return;
                        int uid = socket.getPeerCredentials().getUid();
                        if (uid != 0 && uid != 2000) continue;
                        socket.setSoTimeout(1500);
                        reply(socket, secret);
                    } catch (java.io.IOException ignored) {
                        // A disconnected client leaves the next request slot available.
                    }
                }
            }
        } catch (Exception error) {
            diagnostics.error("dev bridge", new IllegalStateException(error.getClass().getSimpleName()));
        }
    }

    private void reply(LocalSocket socket, byte[] secret) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        StringBuilder line = new StringBuilder();
        for (int ch; (ch = in.read()) != '\n'; ) {
            if (ch < 0 || line.length() >= REQUEST_LIMIT) return;
            line.append((char) ch);
        }
        JSONObject request;
        try {
            request = new JSONObject(line.toString());
        } catch (org.json.JSONException ignored) {
            return;
        }
        byte[] supplied = request.optString("key").getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(secret, supplied)) return;
        JSONObject response = new JSONObject().put("jsonrpc", "2.0").put("id", request.opt("id"));
        try {
            response.put("result", execute(request.getString("method"), request.getJSONObject("params")));
        } catch (Exception error) {
            response.put("error", new JSONObject().put("code", -32602).put("message", "Invalid method or parameters"));
        }
        socket.getOutputStream().write((response + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private Object execute(String method, JSONObject args) throws Exception {
        switch (method) {
            case "tree":
                synchronized (tree) {
                    NodeTree.Node node = args.has("root") ? tree.get(args.getInt("root")) : tree.root();
                    int depth = Math.max(0, Math.min(8, args.optInt("depth", 2)));
                    return node == null ? JSONObject.NULL : branch(node, depth);
                }
            case "find":
                synchronized (tree) {
                    JSONArray matches = new JSONArray();
                    for (NodeTree.Node node : new TreeSelector(args.opt("selector")).find(tree)) matches.put(describe(node, props));
                    return matches;
                }
            case "patch":
                return temporaryRule(args, "patch", args.getJSONObject("props"));
            case "rule":
                return temporaryRule(args, args.getString("action"), args.optJSONObject("data"));
            case "events":
                return events.trace();
            case "eval": {
                String value = runtime.evalDevelopment(args.getString("code"));
                return value == null ? JSONObject.NULL : value;
            }
            case "install":
                return new JSONObject().put("id", runtime.installDevelopment(Base64.decode(args.getString("package"), Base64.NO_WRAP)));
            case "props":
                synchronized (tree) {
                    JSONObject catalog = new JSONObject();
                    for (int key = 0; key < props.size(); key++) {
                        JSONArray tags = new JSONArray();
                        int observed = tree.observedTags(key);
                        for (int tag = 0; tag <= 12; tag++) if ((observed & (1 << tag)) != 0) tags.put(tag);
                        catalog.put(props.name(key), tags);
                    }
                    return catalog;
                }
            case "diagnostics": {
                int stops = 0, errors = 0;
                File file = new File(root, "diagnostics.txt");
                if (file.isFile()) try (BufferedReader in = new BufferedReader(new FileReader(file))) {
                    for (String line; (line = in.readLine()) != null; ) {
                        if (line.startsWith("~")) stops++;
                        if (line.startsWith("!")) errors++;
                    }
                }
                return new JSONObject().put("parserStops", stops).put("errors", errors);
            }
            default:
                throw new IllegalArgumentException("unknown method");
        }
    }

    private JSONObject temporaryRule(JSONObject args, String action, JSONObject data) throws Exception {
        int id = rules.register(OWNER, new TreeSelector(args.opt("selector")), action, data, null);
        rules.refresh();
        main.postDelayed(() -> {
            rules.remove(OWNER, id);
            rules.refresh();
        }, PATCH_TIMEOUT);
        return new JSONObject().put("expiresInMs", PATCH_TIMEOUT);
    }

    private JSONObject branch(NodeTree.Node node, int depth) throws Exception {
        JSONObject result = describe(node, props);
        if (depth == 0) return result;
        JSONArray children = new JSONArray();
        for (int id : node.children) {
            NodeTree.Node child = tree.get(id);
            if (child != null) children.put(branch(child, depth - 1));
        }
        return result.put("children", children);
    }

    static JSONObject describe(NodeTree.Node node, PropTable props) throws Exception {
        JSONObject names = new JSONObject();
        for (int key : node.props.keySet()) names.put(props.name(key), node.props.get(key).tag);
        return new JSONObject().put("id", node.id).put("type", node.type).put("parent", node.parent)
                .put("semanticId", node.semanticId == null ? JSONObject.NULL : node.semanticId).put("props", names);
    }
}
