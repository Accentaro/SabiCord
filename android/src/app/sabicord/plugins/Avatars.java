package app.sabicord.plugins;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.Batch;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.PropTable;
import app.sabicord.themes.Files;

/**
 * Avatars for the people credited on plugins. Phoenix keeps users in Rust, out of reach from here, so avatars come from the
 * images Discord itself draws: an image uri naming {@code /avatars/<user id>/<hash>} is remembered (and saved) for the
 * user ids a plugin credits, and only for those. People not seen yet get Discord's default avatar.
 */
public final class Avatars implements OpVisitor {
    private static final Pattern AVATAR = Pattern.compile("/avatars/(\\d+)/([A-Za-z0-9_]+)");

    private static final byte[] AVATARS_PATH = "/avatars/".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    private final int uriProp;
    private final File file;
    private final Diagnostics diagnostics;
    private final Set<String> wanted = ConcurrentHashMap.newKeySet();
    /** User id to avatar hash. */
    private final Map<String, String> hashes = new ConcurrentHashMap<>();
    private final Map<String, Bitmap> bitmaps = new ConcurrentHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    /** The user whose profile is being opened to read their avatar, and what to do once it is seen. */
    private volatile String pending;
    private volatile Runnable onPending;

    public Avatars(PropTable props, File file, Diagnostics diagnostics) {
        this.uriProp = props.id("uri");
        this.file = file;
        this.diagnostics = diagnostics;
        try {
            if (file.isFile()) {
                JSONObject saved = new JSONObject(new String(Files.readBytes(file), StandardCharsets.UTF_8));
                for (java.util.Iterator<String> keys = saved.keys(); keys.hasNext(); ) {
                    String id = keys.next();
                    hashes.put(id, saved.getString(id));
                }
            }
        } catch (Exception error) {
            diagnostics.error("avatars", error);
        }
    }

    /** Remembers avatars for these user ids from now on. */
    public void want(Iterable<PluginRepository.Person> people) {
        for (PluginRepository.Person person : people) if (!person.userId.isEmpty()) wanted.add(person.userId);
    }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (prop != uriProp || tag != 6 || wanted.isEmpty() || !OpWalker.stringContains(batch.bytes(), at, AVATARS_PATH)) return;
        String uri = OpWalker.readString(batch.bytes(), at);
        Matcher match = AVATAR.matcher(uri);
        if (!match.find() || !wanted.contains(match.group(1))) return;
        String previous = hashes.put(match.group(1), match.group(2));
        if (!match.group(2).equals(previous)) save();
        Runnable seen = match.group(1).equals(pending) ? onPending : null;
        if (seen != null) {
            onPending = null;
            main.post(seen);
        }
    }

    private void save() {
        try {
            JSONObject out = new JSONObject();
            for (Map.Entry<String, String> entry : hashes.entrySet()) out.put(entry.getKey(), entry.getValue());
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
            Files.write(file, out.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) {
            diagnostics.error("avatars", error);
        }
    }

    public boolean known(String userId) { return hashes.containsKey(userId); }

    /**
     * Finds the avatars of users Discord has not shown yet, one at a time. Phoenix keeps users in its Rust guest, so the
     * only lookup it offers is opening their profile: that is done under whatever the caller has on screen, and closed
     * again with Back as soon as the avatar has been drawn (a profile that never draws one is left alone, since a Back
     * with nothing open would leave the screen the user is on). {@code each} runs on the main thread per user found.
     */
    public void resolve(android.app.Activity activity, java.util.List<String> userIds, Consumer<String> each) {
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
        for (String id : userIds) if (!known(id) && !queue.contains(id)) queue.add(id);
        if (!queue.isEmpty()) main.post(() -> next(activity, queue, each));
    }

    private void next(android.app.Activity activity, java.util.ArrayDeque<String> queue, Consumer<String> each) {
        String id = queue.poll();
        if (id == null) return;
        if (pending != null) {
            // One lookup at a time: try again after the one running.
            queue.addFirst(id);
            main.postDelayed(() -> next(activity, queue, each), 500);
            return;
        }
        pending = id;
        Runnable timeout = () -> {
            pending = null;
            onPending = null;
            next(activity, queue, each);
        };
        onPending = () -> {
            main.removeCallbacks(timeout);
            // Let the profile finish opening, then close it and move on.
            main.postDelayed(() -> {
                try {
                    activity.onBackPressed();
                } catch (Throwable error) {
                    diagnostics.error("avatar lookup", error);
                }
                pending = null;
                each.accept(id);
                main.postDelayed(() -> next(activity, queue, each), 600);
            }, 500);
        };
        if (!DeepLink.open("users/" + id, diagnostics)) {
            pending = null;
            onPending = null;
            return;
        }
        main.postDelayed(timeout, 6000);
    }

    /** The avatar's URL: the one seen in Discord, else Discord's default avatar for that user id. */
    public String url(String userId) {
        String hash = hashes.get(userId);
        if (hash != null) return "https://cdn.discordapp.com/avatars/" + userId + "/" + hash + ".png?size=128";
        long index = 0;
        try {
            index = (Long.parseLong(userId) >> 22) % 6;
        } catch (NumberFormatException ignored) {
            // Not a snowflake: the first default avatar.
        }
        return "https://cdn.discordapp.com/embed/avatars/" + index + ".png";
    }

    /** Loads a user's avatar off the main thread and hands it over on the main thread (not at all on failure). */
    public void load(String userId, Consumer<Bitmap> done) {
        String url = url(userId);
        Bitmap cached = bitmaps.get(url);
        if (cached != null) {
            done.accept(cached);
            return;
        }
        new Thread(() -> {
            try {
                byte[] bytes = Files.download(url);
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bitmap == null) return;
                bitmaps.put(url, bitmap);
                main.post(() -> done.accept(bitmap));
            } catch (Exception error) {
                diagnostics.error("avatar", error);
            }
        }, "sabicord-avatar").start();
    }
}
