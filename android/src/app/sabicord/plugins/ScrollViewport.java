package app.sabicord.plugins;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.sabicord.bridge.HostViews;

/** Measures the visible viewport of selected native scroll views on the Android UI thread. */
final class ScrollViewport {
    private final Map<Integer, Watch> watches = new HashMap<>();
    private final Map<Integer, Double> limits = new ConcurrentHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean posted = new AtomicBoolean();
    private final Runnable refresh;
    private volatile Set<Integer> requested = Collections.emptySet();

    ScrollViewport(Runnable refresh) { this.refresh = refresh; }

    Double limit(int id) { return limits.get(id); }

    void apply(HostViews views, Set<Integer> targets) {
        if (targets.isEmpty() && requested.isEmpty()) return;
        requested = targets;
        if (!posted.compareAndSet(false, true)) return;
        // Phoenix posts host view creation to the UI thread from its guest op handler.
        main.post(() -> {
            posted.set(false);
            reconcile(views, requested);
        });
    }

    private void reconcile(HostViews views, Set<Integer> targets) {
        watches.entrySet().removeIf(entry -> {
            int id = entry.getKey();
            Watch watch = entry.getValue();
            if (targets.contains(id) && views.get(id) == watch.view) return false;
            watch.detach();
            if (limits.remove(id) != null && targets.contains(id)) refresh.run();
            return true;
        });
        for (int id : targets) {
            if (watches.containsKey(id)) continue;
            View view = views.get(id);
            if (view != null) watches.put(id, new Watch(id, view));
        }
    }

    private final class Watch implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private final int id;
        private final View view;
        private ViewTreeObserver observer;
        private final Rect window = new Rect();
        private final Rect visible = new Rect();
        private final Runnable settle = this::measure;
        private int windowWidth, windowHeight, lastHeight, lastVisible;

        Watch(int id, View view) {
            this.id = id;
            this.view = view;
            view.addOnAttachStateChangeListener(this);
            if (view.isAttachedToWindow()) onViewAttachedToWindow(view);
        }

        void detach() {
            view.removeOnAttachStateChangeListener(this);
            stopMeasuring();
        }

        private void stopMeasuring() {
            view.removeCallbacks(settle);
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
            observer = null;
            lastHeight = lastVisible = 0;
        }

        @Override public void onViewAttachedToWindow(View attached) {
            observer = attached.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
            onPreDraw();
        }

        @Override public void onViewDetachedFromWindow(View detached) {
            stopMeasuring();
            if (limits.remove(id) != null) refresh.run();
        }

        @Override public boolean onPreDraw() {
            view.getWindowVisibleDisplayFrame(window);
            if (window.width() != windowWidth || window.height() != windowHeight) {
                windowWidth = window.width();
                windowHeight = window.height();
                lastHeight = lastVisible = 0;
                if (limits.remove(id) != null) refresh.run();
            }
            int height = view.getHeight();
            int available = visibleHeight();
            if (height != lastHeight || available != lastVisible) {
                lastHeight = height;
                lastVisible = available;
                view.removeCallbacks(settle);
                // The sheet's entrance changes its visible bounds while the layout size is already final.
                if (available > 0 && available < height) view.postDelayed(settle, 180);
            }
            return true;
        }

        private int visibleHeight() {
            return view.isShown() && view.getLocalVisibleRect(visible) ? visible.height() : 0;
        }

        private void measure() {
            int available = visibleHeight();
            if (available != lastVisible || view.getHeight() != lastHeight) {
                onPreDraw();
                return;
            }
            if (available <= 0 || available >= lastHeight) return;
            double limit = Math.max(1, Math.floor(available / view.getResources().getDisplayMetrics().density));
            if (!Double.valueOf(limit).equals(limits.put(id, limit))) refresh.run();
        }
    }
}
