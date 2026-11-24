package app.sabicord.plugins;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.PropTable;

/** Consumes local slash commands at the composer before the guest handles the Send press. */
final class Commands {
    private static final class Registration {
        final int id, callback;
        final String owner;

        Registration(int id, int callback, String owner) {
            this.id = id;
            this.callback = callback;
            this.owner = owner;
        }
    }

    private final Map<String, Registration> commands = new HashMap<>();
    private final NodeTree tree;
    private final ChatBridge chat;
    private final BiConsumer<Integer, String> callback;
    private final int press, value;
    private int next;

    Commands(NodeTree tree, PropTable props, ChatBridge chat, BiConsumer<Integer, String> callback) {
        this.tree = tree;
        this.chat = chat;
        this.callback = callback;
        press = props.id("press");
        value = props.id("value");
    }

    synchronized int register(String owner, String name, int callback) {
        if (!name.matches("[a-z][a-z0-9-]{0,31}") || commands.containsKey(name)) {
            throw new IllegalArgumentException("invalid or already registered command");
        }
        int id = ++next;
        commands.put(name, new Registration(id, callback, owner));
        return id;
    }

    synchronized void remove(String owner, int id) {
        commands.values().removeIf(command -> command.id == id && command.owner.equals(owner));
    }

    byte[] filter(byte[] frame) {
        synchronized (this) {
            if (commands.isEmpty()) return null;
        }
        return DispatchFilter.filter(frame, this::send);
    }

    private boolean send(int id, int event) {
        if (event != press) return false;
        NodeTree.Node composer;
        String line;
        synchronized (tree) {
            NodeTree.Node sender = tree.get(id);
            if (sender == null || !"send".equals(sender.semanticId)) return false;
            composer = chat.composer();
            line = composer == null ? null : composer.string(value);
        }
        if (line == null || !line.startsWith("/") || line.indexOf('\n') >= 0) return false;
        int space = line.indexOf(' ');
        String name = line.substring(1, space < 0 ? line.length() : space);
        Registration command;
        synchronized (this) { command = commands.get(name); }
        if (command == null) return false;
        chat.clearIf(composer.id, line);
        callback.accept(command.callback, JSONObject.quote(space < 0 ? "" : line.substring(space + 1).trim()));
        return true;
    }
}
