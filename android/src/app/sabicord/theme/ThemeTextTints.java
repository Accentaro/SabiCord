package app.sabicord.theme;

import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.TreeSelector;

/** Tints mounted text after native animation renders it, without replacing the guest's label or worklet. */
final class ThemeTextTints {
    private final NodeTree tree;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean pending = new AtomicBoolean();
    private final Map<View, Integer> applied = new WeakHashMap<>();
    private volatile Map<TreeSelector, Integer> styles = Collections.emptyMap();
    private volatile HostViews views;

    ThemeTextTints(NodeTree tree) { this.tree = tree; }

    void select(Map<TreeSelector, Integer> next) {
        boolean hadTints = !styles.isEmpty();
        styles = next;
        if (hadTints || !next.isEmpty()) requestRefresh();
    }

    void apply(HostViews hostViews) {
        views = hostViews;
        if (!styles.isEmpty()) requestRefresh();
    }

    private void requestRefresh() {
        if (pending.compareAndSet(false, true)) main.post(() -> {
            pending.set(false);
            refresh();
        });
    }

    private void refresh() {
        HostViews hostViews = views;
        if (hostViews == null) return;
        Map<View, Integer> targets = new IdentityHashMap<>();
        synchronized (tree) {
            styles.forEach((selector, color) -> {
                for (NodeTree.Node node : selector.find(tree)) {
                    if (!"text".equals(node.type)) continue;
                    View view = hostViews.get(node.id);
                    if (view != null) targets.put(view, color);
                }
            });
        }
        applied.entrySet().removeIf(entry -> {
            View view = entry.getKey();
            if (targets.containsKey(view)) return false;
            if (view.getLayerType() == View.LAYER_TYPE_HARDWARE) view.setLayerType(View.LAYER_TYPE_NONE, null);
            return true;
        });
        targets.forEach((view, color) -> {
            Integer previous = applied.get(view);
            int layer = view.getLayerType();
            if (previous != null && layer == View.LAYER_TYPE_HARDWARE && previous.equals(color)) return;
            if (layer != View.LAYER_TYPE_NONE && (previous == null || layer != View.LAYER_TYPE_HARDWARE)) {
                applied.remove(view);
                return;
            }
            Paint paint = new Paint();
            paint.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
            if (layer == View.LAYER_TYPE_HARDWARE) view.setLayerPaint(paint);
            else view.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
            applied.put(view, color);
        });
    }
}
