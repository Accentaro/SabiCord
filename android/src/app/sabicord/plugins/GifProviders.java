package app.sabicord.plugins;

import android.net.Uri;
import android.os.SystemClock;

import app.sabicord.bridge.OpWalker;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Adds alternate results to the specific REST callbacks that feed the native GIF picker. */
final class GifProviders {
    // Recheck the REST method and tagged arguments on a newer Phoenix build before enabling it.
    private static final long SUPPORTED_BUILD = 357200;
    static final int REQUEST_ID = 417;
    private static final int REST_CALLBACK = 321;
    private static final Pattern ROUTE = Pattern.compile("/api/v[0-9]+/gifs/(search|suggest|trending|trending-gifs)");
    private static final long EXPIRES_MS = 12_000;

    private static final class Config {
        final String owner, giphyKey, tenorKey, rendition;
        final boolean klipy;

        Config(String owner, JSONObject args) {
            this.owner = owner;
            this.giphyKey = providerKey(args, "giphy");
            this.tenorKey = providerKey(args, "tenor");
            this.klipy = args.optBoolean("klipy", true);
            switch (args.optString("quality")) {
                case "high": rendition = "original"; break;
                case "low": rendition = "fixed_height_small"; break;
                default: rendition = "fixed_height";
            }
        }

        private static String providerKey(JSONObject args, String provider) {
            if (!args.optBoolean(provider)) return "";
            String value = args.optString(provider + "Key");
            if (!value.matches("[A-Za-z0-9]{8,64}")) throw new IllegalArgumentException("invalid GIF provider API key");
            return value;
        }
    }

    private static final class Request {
        final long start = SystemClock.elapsedRealtime();
        final Config config;
        final String operation, slot;
        final int limit;
        final CompletableFuture<Object> result = new CompletableFuture<>();

        Request(Config config, String operation, int limit) {
            this.config = config;
            this.operation = operation;
            this.slot = operation.equals("trending-gifs") ? "search" : operation;
            this.limit = limit;
        }
    }

    private final Events events;
    private final boolean supported;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(4, 4, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), task -> new Thread(task, "sabicord-gifs"));
    private final Map<Integer, Request> pending = new ConcurrentHashMap<>();
    private final Map<String, Request> latest = new ConcurrentHashMap<>();
    private volatile Config config;

    GifProviders(Events events, long versionCode) {
        this.events = events;
        supported = versionCode == SUPPORTED_BUILD;
        worker.allowCoreThreadTimeOut(true);
    }

    void configure(String owner, JSONObject args) {
        if (!supported) {
            throw new IllegalStateException("GIF Providers cannot start on this Discord build. Update Sabicord for your Discord version.");
        }
        config = args.optBoolean("giphy") || args.optBoolean("tenor") ? new Config(owner, args) : null;
        pending.clear();
        latest.clear();
    }

    void disable(String owner) {
        Config active = config;
        if (active != null && active.owner.equals(owner)) configure(owner, new JSONObject());
    }

    boolean enabled() { return config != null; }

    void request(int id, String rawUrl) {
        Config active = config;
        if (active == null) return;
        Uri url = Uri.parse(rawUrl);
        if (!"discord.com".equals(url.getHost()) && !"canary.discord.com".equals(url.getHost())) return;
        String path = url.getPath();
        if (path == null) return;
        Matcher route = ROUTE.matcher(path);
        if (!route.matches()) return;
        String operation = route.group(1);
        String query = url.getQueryParameter("q");
        if (query == null) query = "";
        if (query.length() > 150 || ((operation.equals("search") || operation.equals("suggest")) && query.isEmpty())) return;
        String locale = url.getQueryParameter("locale");
        String language = locale == null ? "en-US" : locale;
        int limit;
        try {
            limit = Math.max(1, Math.min(100, Integer.parseInt(url.getQueryParameter("limit"))));
        } catch (NumberFormatException ignored) {
            limit = 50;
        }
        pending.values().removeIf(item -> SystemClock.elapsedRealtime() - item.start > EXPIRES_MS);
        Request item = new Request(active, operation, limit);
        latest.put(item.slot, item);
        pending.put(id, item);
        CompletableFuture<Object> tenor = fetch(item, query, language, true);
        CompletableFuture<Object> giphy = fetch(item, query, language, false);
        tenor.thenCombine(giphy, (first, second) -> {
            if (first == null) return second;
            if (second == null) return first;
            try {
                return merge(item, first, second);
            } catch (Exception ignored) {
                return first;
            }
        }).thenAccept(item.result::complete);
    }

    private boolean isCurrent(Request item) {
        return config == item.config && latest.get(item.slot) == item;
    }

    private CompletableFuture<Object> fetch(Request item, String term, String locale, boolean tenor) {
        String key = tenor ? item.config.tenorKey : item.config.giphyKey;
        if (key.isEmpty()) return CompletableFuture.completedFuture(null);
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return isCurrent(item) ? load(item, term, locale, key, tenor) : null;
                } catch (Exception ignored) {
                    return null;
                }
            }, worker);
        } catch (RejectedExecutionException busy) {
            return CompletableFuture.completedFuture(null);
        }
    }

    private static Object load(Request item, String term, String locale, String key, boolean tenor) throws Exception {
        Config config = item.config;
        if (tenor) switch (item.operation) {
            case "suggest": return Tenor.suggestions(key, term, locale);
            case "trending":
                return new JSONObject().put("categories", Tenor.categories(key, locale))
                        .put("gifs", Tenor.gifs(key, config.rendition, "", locale, 1));
            default: return Tenor.gifs(key, config.rendition, term, locale, item.limit);
        }
        String language = locale.split("[-_]", 2)[0].toLowerCase(Locale.ROOT);
        switch (item.operation) {
            case "suggest": return Giphy.suggestions(key, term);
            case "trending":
                return new JSONObject().put("categories", Giphy.categories(key, config.rendition))
                        .put("gifs", Giphy.gifs(key, config.rendition, "", language, 1));
            default: return Giphy.gifs(key, config.rendition, term, language, item.limit);
        }
    }

    byte[] response(byte[] frame) {
        if (pending.isEmpty() || frame.length < 16) return frame;
        if (frame[0] == 3) return defer(frame) ? new byte[0] : frame;
        if (frame[0] != 4) return frame;
        int start = 16 + OpWalker.readI32(frame, 12);
        if (start < 16 || start > frame.length) return frame;
        for (int at = start; at < frame.length; ) {
            if (frame.length - at < 4) return frame;
            int size = OpWalker.readI32(frame, at);
            if (size < 0 || size > frame.length - at - 4) return frame;
            at += 4 + size;
        }
        ByteArrayOutputStream rest = null;
        for (int at = start; at < frame.length; ) {
            int size = OpWalker.readI32(frame, at);
            int next = at + 4 + size;
            if (size >= 21 && isRestCallback(frame, at + 4) && defer(Arrays.copyOfRange(frame, at + 4, next))) {
                if (rest == null) {
                    rest = new ByteArrayOutputStream(frame.length);
                    rest.write(frame, 0, at);
                }
            } else if (rest != null) {
                rest.write(frame, at, next - at);
            }
            at = next;
        }
        if (rest == null) return frame;
        return rest.size() == start ? new byte[0] : rest.toByteArray();
    }

    private boolean defer(byte[] frame) {
        if (!isRestCallback(frame, 0)) return false;
        int body = 16 + OpWalker.readI32(frame, 12);
        if (body < 21 || body >= frame.length || (frame[body] != '[' && frame[body] != '{')) return false;
        int id = MessageHook.integerArgument(frame, REQUEST_ID);
        Request item = pending.remove(id);
        if (item == null || !isCurrent(item)) return false;
        item.result.thenAccept(alternate -> {
            byte[] output = frame;
            if (alternate != null && isCurrent(item)) {
                try {
                    Object stock = new JSONTokener(new String(frame, body, frame.length - body, StandardCharsets.UTF_8)).nextValue();
                    Object merged = item.config.klipy ? merge(item, stock, alternate) : alternate;
                    byte[] payload = merged.toString().getBytes(StandardCharsets.UTF_8);
                    output = Arrays.copyOf(frame, body + payload.length);
                    System.arraycopy(payload, 0, output, body, payload.length);
                } catch (Exception ignored) {
                    // Keep the original callback intact if Phoenix changes the JSON shape.
                }
            }
            events.send(output);
        });
        return true;
    }

    private static boolean isRestCallback(byte[] frame, int start) {
        return frame[start] == 3 && ((frame[start + 4] & 255) | ((frame[start + 5] & 255) << 8)) == REST_CALLBACK;
    }

    private static Object merge(Request item, Object stock, Object alternate) throws Exception {
        if (item.operation.equals("trending")) {
            JSONObject first = (JSONObject) stock, second = (JSONObject) alternate;
            return first.put("categories", interleave(first.getJSONArray("categories"), second.getJSONArray("categories"), "name", 64))
                    .put("gifs", interleave(first.getJSONArray("gifs"), second.getJSONArray("gifs"), "src", 12));
        }
        boolean suggestions = item.operation.equals("suggest");
        return interleave((JSONArray) stock, (JSONArray) alternate, suggestions ? "" : "url", suggestions ? 5 : item.limit);
    }

    private static JSONArray interleave(JSONArray stock, JSONArray alternate, String identity, int limit) {
        JSONArray result = new JSONArray();
        Set<String> seen = new HashSet<>();
        JSONArray[] pages = {stock, alternate};
        for (int i = 0; i < Math.max(stock.length(), alternate.length()) && result.length() < limit; i++) {
            for (JSONArray page : pages) {
                Object value = page.opt(i);
                String key = identity.isEmpty() && value instanceof String ? (String) value
                        : value instanceof JSONObject ? ((JSONObject) value).optString(identity) : "";
                if (identity.equals("name") || identity.isEmpty()) key = key.toLowerCase(Locale.ROOT);
                if (!key.isEmpty() && seen.add(key)) result.put(value);
                if (result.length() == limit) break;
            }
        }
        return result;
    }
}
