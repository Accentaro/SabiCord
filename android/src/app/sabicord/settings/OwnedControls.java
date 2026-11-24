package app.sabicord.settings;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.HostViews;
import app.sabicord.theme.CompiledTheme;

/** Mounts the shared settings controls inside Sabicord-owned Phoenix views. */
public final class OwnedControls {
    private static final class Installed {
        final ViewGroup parent;
        final View child;
        final CompiledTheme theme;

        Installed(ViewGroup parent, View child, CompiledTheme theme) {
            this.parent = parent;
            this.child = child;
            this.theme = theme;
        }

        void remove() {
            if (child.getParent() == parent) parent.removeView(child);
        }
    }

    private final PluginPage.Handler callback;
    private final Diagnostics diagnostics;
    private final Map<Integer, JSONObject> definitions = new ConcurrentHashMap<>();
    private final Map<Integer, Installed> installed = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable redraw = this::refresh;
    private final java.util.concurrent.atomic.AtomicBoolean queued = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile HostViews views;
    private volatile CompiledTheme theme = CompiledTheme.NONE;
    private volatile boolean deleted;

    public OwnedControls(java.util.function.BiConsumer<Integer, String> callback, Diagnostics diagnostics) {
        this.callback = callback::accept;
        this.diagnostics = diagnostics;
    }

    public void register(int id, JSONObject component) { definitions.put(id, component); }

    public void remove(int id) {
        if (definitions.remove(id) != null) deleted = true;
    }

    public void apply(HostViews views, CompiledTheme theme) {
        if (definitions.isEmpty() && !deleted) return;
        this.views = views;
        this.theme = theme;
        if (Looper.myLooper() == Looper.getMainLooper()) refresh();
        else if (queued.compareAndSet(false, true)) main.post(redraw);
    }

    private void refresh() {
        queued.set(false);
        deleted = false;
        HostViews current = views;
        CompiledTheme palette = theme;
        installed.entrySet().removeIf(entry -> {
            if (definitions.containsKey(entry.getKey())) return false;
            entry.getValue().remove();
            return true;
        });
        definitions.forEach((id, node) -> {
            View view = current.get(id);
            if (!(view instanceof ViewGroup)) return;
            ViewGroup parent = (ViewGroup) view;
            Installed previous = installed.get(id);
            if (previous != null && previous.parent == parent && previous.theme == palette && previous.child.getParent() == parent) return;
            Activity activity = ThemesPage.activityOf(parent.getContext());
            if (activity == null) return;
            try {
                if (previous != null) previous.remove();
                View child = new PluginPage(new Ui(activity, palette), callback).row(node, null);
                if (child == null) return;
                parent.addView(child);
                ViewGroup.LayoutParams layout = child.getLayoutParams();
                layout.width = ViewGroup.LayoutParams.MATCH_PARENT;
                layout.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                child.setLayoutParams(layout);
                installed.put(id, new Installed(parent, child, palette));
            } catch (RuntimeException error) {
                definitions.remove(id);
                installed.remove(id);
                diagnostics.error("owned control", new IllegalStateException(error.getClass().getSimpleName()));
            }
        });
    }
}
