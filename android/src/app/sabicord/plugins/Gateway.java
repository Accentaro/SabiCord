package app.sabicord.plugins;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

import app.sabicord.bridge.OpWalker;

/** Reads incoming dispatches and retains only the fields exposed by user.current(). */
final class Gateway {
    private static final byte[] EVENT_KEY = {'"', 't', '"', ':', '"'};
    private static final String[] USER_FIELDS = {"id", "username", "global_name", "avatar", "discriminator", "bot"};

    private static final class Subscription {
        final String plugin, event;
        final int callback;

        Subscription(String plugin, String event, int callback) {
            this.plugin = plugin;
            this.event = event;
            this.callback = callback;
        }
    }

    private static final class UserSnapshot {
        final String id, json;

        UserSnapshot(String id, String json) {
            this.id = id;
            this.json = json;
        }
    }

    private final Map<Integer, Subscription> listeners = new LinkedHashMap<>();
    private final BiConsumer<Integer, String> callback;
    private volatile UserSnapshot user;
    private int next;

    Gateway(BiConsumer<Integer, String> callback) {
        this.callback = callback;
    }

    synchronized int add(String plugin, String event, int callback) {
        if (!event.matches("[A-Z][A-Z0-9_]{0,63}")) throw new IllegalArgumentException("invalid gateway event name");
        int id = ++next;
        listeners.put(id, new Subscription(plugin, event, callback));
        return id;
    }

    synchronized void remove(String plugin, int id) {
        Subscription listener = listeners.get(id);
        if (listener != null && listener.plugin.equals(plugin)) listeners.remove(id);
    }

    String user() {
        UserSnapshot snapshot = user;
        return snapshot == null ? "null" : snapshot.json;
    }

    String userId() {
        UserSnapshot snapshot = user;
        return snapshot == null ? null : snapshot.id;
    }

    void inspect(byte[] frame) {
        if (frame == null || frame.length < 16) return;
        if (frame[0] == 3) event(frame, 0, frame.length);
        else if (frame[0] == 4) {
            int header = OpWalker.readI32(frame, 12);
            if (header < 0 || header > frame.length - 16) return;
            for (int at = 16 + header; at <= frame.length - 4; ) {
                int length = OpWalker.readI32(frame, at);
                at += 4;
                if (length < 0 || length > frame.length - at) return;
                if (length >= 16 && frame[at] == 3) event(frame, at, length);
                at += length;
            }
        }
    }

    private void event(byte[] frame, int from, int length) {
        int limit = from + length, payload = from + 16;
        int type = key(frame, payload, Math.min(limit, payload + 512));
        if (type < 0) return;
        int nameStart = type + EVENT_KEY.length, nameEnd = nameStart;
        while (nameEnd < limit && nameEnd - nameStart < 64 &&
                ((frame[nameEnd] >= 'A' && frame[nameEnd] <= 'Z') || frame[nameEnd] == '_' ||
                        (frame[nameEnd] >= '0' && frame[nameEnd] <= '9'))) nameEnd++;
        if (nameEnd == nameStart || nameEnd >= limit || frame[nameEnd] != '"') return;
        String name = new String(frame, nameStart, nameEnd - nameStart, StandardCharsets.US_ASCII);
        boolean ready = "READY".equals(name), userUpdate = "USER_UPDATE".equals(name);
        List<Integer> interested = new ArrayList<>();
        synchronized (this) {
            for (Subscription listener : listeners.values()) {
                if (listener.event.equals(name)) interested.add(listener.callback);
            }
        }
        if (!ready && !userUpdate && interested.isEmpty()) return;
        int start = type;
        while (start >= payload && frame[start] != '{') start--;
        if (start < payload) return;
        int end = objectEnd(frame, start, limit);
        if (end < 0) return;
        try {
            JSONObject event = new JSONObject(new String(frame, start, end - start, StandardCharsets.UTF_8));
            if (event.optInt("op", -1) != 0 || !name.equals(event.optString("t"))) return;
            Object data = event.opt("d");
            if (data == null) return;
            if ((ready || userUpdate) && data instanceof JSONObject) {
                JSONObject fields = (JSONObject) data;
                updateUser(ready ? fields.optJSONObject("user") : fields);
            }
            if (!interested.isEmpty()) {
                redact(data);
                String json = data instanceof String ? JSONObject.quote((String) data) : data.toString();
                for (int id : interested) callback.accept(id, json);
            }
        } catch (JSONException ignored) {
            // Some module events contain other JSON. Leave the guest dispatch as it arrived.
        }
    }

    private void updateUser(JSONObject next) throws JSONException {
        if (next == null || !next.has("id")) return;
        JSONObject clean = new JSONObject();
        for (String field : USER_FIELDS) if (next.has(field)) clean.put(field, next.opt(field));
        user = new UserSnapshot(next.optString("id", null), clean.toString());
    }

    private static void redact(Object value) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (java.util.Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                String lower = key.toLowerCase(Locale.ROOT);
                if (lower.equals("authorization") || lower.equals("session_id") || lower.equals("auth") ||
                        lower.equals("token") || lower.endsWith("_token")) keys.remove();
                else redact(object.opt(key));
            }
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) redact(array.opt(i));
        }
    }

    private static int key(byte[] frame, int start, int end) {
        outer:
        for (int at = start; at <= end - EVENT_KEY.length; at++) {
            for (int i = 0; i < EVENT_KEY.length; i++) if (frame[at + i] != EVENT_KEY[i]) continue outer;
            return at;
        }
        return -1;
    }

    private static int objectEnd(byte[] frame, int start, int end) {
        int depth = 0;
        boolean string = false;
        for (int at = start; at < end; at++) {
            byte b = frame[at];
            if (string && b == '\\') at++;
            else if (b == '"') string = !string;
            else if (!string) {
                if (b == '{' || b == '[') depth++;
                else if ((b == '}' || b == ']') && --depth == 0) return at + 1;
            }
        }
        return -1;
    }
}
