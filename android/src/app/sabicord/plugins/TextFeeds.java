package app.sabicord.plugins;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import app.sabicord.Diagnostics;
import app.sabicord.themes.Files;

/** Refresh plugin feeds off the shared QuickJS thread, including after transient network failures. */
final class TextFeeds {
    private static final long MINUTE = 60_000;
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1,
            task -> new Thread(task, "sabicord-feeds"));
    private final Map<Integer, Feed> feeds = new HashMap<>();
    private final IntConsumer notify;
    private final Diagnostics diagnostics;

    TextFeeds(IntConsumer notify, Diagnostics diagnostics) {
        this.notify = notify;
        this.diagnostics = diagnostics;
        worker.setRemoveOnCancelPolicy(true);
    }

    private final class Feed implements Runnable {
        final String owner, url;
        final int callback;
        final long interval;
        String pending;
        ScheduledFuture<?> future;

        Feed(String owner, String url, int callback, long interval) {
            this.owner = owner;
            this.url = url;
            this.callback = callback;
            this.interval = interval;
        }

        public void run() {
            String text = null;
            try {
                text = new String(Files.download(url), StandardCharsets.UTF_8);
            } catch (IOException error) {
                diagnostics.info("[" + owner + "] feed refresh failed: " + error.getClass().getSimpleName());
            }
            synchronized (TextFeeds.this) {
                if (feeds.get(callback) != this) return;
                pending = text;
                future = worker.schedule(this, text == null ? MINUTE : interval, TimeUnit.MILLISECONDS);
            }
            if (text != null) notify.accept(callback);
        }
    }

    synchronized int watch(String owner, String url, int callback, long interval, long delay) {
        if (!url.startsWith("https://") || interval < MINUTE || delay < 0 || delay > interval || feeds.containsKey(callback))
            throw new IllegalArgumentException("invalid feed subscription");
        Feed feed = new Feed(owner, url, callback, interval);
        feeds.put(callback, feed);
        feed.future = worker.schedule(feed, delay, TimeUnit.MILLISECONDS);
        return callback;
    }

    synchronized String take(String owner, int callback) {
        Feed feed = feeds.get(callback);
        if (feed == null || !feed.owner.equals(owner) || feed.pending == null) return "null";
        String text = feed.pending;
        feed.pending = null;
        return JSONObject.quote(text);
    }

    synchronized void remove(String owner, int callback) {
        Feed feed = feeds.get(callback);
        if (feed != null && feed.owner.equals(owner)) {
            feeds.remove(callback);
            feed.future.cancel(false);
        }
    }
}
