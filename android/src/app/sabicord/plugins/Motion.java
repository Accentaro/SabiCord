package app.sabicord.plugins;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.sabicord.bridge.HostViews;

/** Animates the visibility of owned views after Phoenix applies their layout. */
final class Motion {
    static final class Timing {
        final long duration;
        final Interpolator easing;

        Timing(JSONObject options) {
            duration = Math.max(0, Math.min(1000, options.optLong("duration", 0)));
            switch (options.optString("easing")) {
                case "standard": easing = new PathInterpolator(0.4f, 0f, 0.2f, 1f); break;
                case "decelerate": easing = new PathInterpolator(0f, 0f, 0.2f, 1f); break;
                case "accelerate": easing = new PathInterpolator(0.4f, 0f, 1f, 1f); break;
                default: easing = new LinearInterpolator();
            }
        }
    }

    private static final class Target {
        final boolean visible;
        final Timing timing;

        Target(boolean visible, Timing timing) {
            this.visible = visible;
            this.timing = timing;
        }
    }

    private static final class Applied {
        final View view;
        final boolean visible;

        Applied(View view, boolean visible) {
            this.view = view;
            this.visible = visible;
        }
    }

    private static final class Shift {
        final float offset;
        final Timing timing;

        Shift(float offset, Timing timing) {
            this.offset = offset;
            this.timing = timing;
        }
    }

    private final Map<Integer, Target> targets = new ConcurrentHashMap<>();
    private final Map<Integer, Shift> shifts = new ConcurrentHashMap<>();
    private final Map<Integer, Applied> applied = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean pending = new AtomicBoolean();
    private final Runnable update = () -> {
        pending.set(false);
        refresh();
    };
    private volatile HostViews views;
    private volatile boolean removed;

    void set(int id, boolean visible, Timing timing) {
        Target last = targets.get(id);
        if (last == null || last.visible != visible) targets.put(id, new Target(visible, timing));
    }

    void remove(int id) {
        if (targets.remove(id) != null) removed = true;
    }

    void shift(int id, float offset, Timing timing) {
        if (timing.duration != 0 && offset != 0) shifts.put(id, new Shift(offset, timing));
    }

    void apply(HostViews hostViews) {
        views = hostViews;
        if (!removed && targets.isEmpty() && shifts.isEmpty()) return;
        if (Looper.myLooper() == Looper.getMainLooper()) refresh();
        else if (pending.compareAndSet(false, true)) main.post(update);
    }

    private void refresh() {
        HostViews hostViews = views;
        if (hostViews == null) return;
        removed = false;
        shifts.forEach((id, shift) -> {
            if (!shifts.remove(id, shift)) return;
            View view = hostViews.get(id);
            if (view == null) return;
            float offset = shift.offset * view.getResources().getDisplayMetrics().density;
            view.animate().cancel();
            view.setTranslationX(view.getTranslationX() + offset);
            view.animate().translationX(0f).setDuration(shift.timing.duration).setInterpolator(shift.timing.easing).start();
        });
        applied.entrySet().removeIf(entry -> {
            if (targets.containsKey(entry.getKey())) return false;
            entry.getValue().view.animate().cancel();
            return true;
        });
        targets.forEach((id, target) -> {
            View view = hostViews.get(id);
            if (view == null) return;
            Applied last = applied.get(id);
            if (last != null && last.view == view && last.visible == target.visible) return;
            applied.put(id, new Applied(view, target.visible));
            view.animate().cancel();
            float alpha = target.visible ? 1f : 0f;
            float scale = target.visible ? 1f : 0.6f;
            if (last == null || last.view != view || target.timing.duration == 0) {
                view.setAlpha(alpha);
                view.setScaleX(scale);
                view.setScaleY(scale);
                view.setVisibility(target.visible ? View.VISIBLE : View.INVISIBLE);
            } else {
                view.setVisibility(View.VISIBLE);
                view.animate().alpha(alpha).scaleX(scale).scaleY(scale)
                        .setDuration(target.timing.duration).setInterpolator(target.timing.easing)
                        .withEndAction(() -> view.setVisibility(target.visible ? View.VISIBLE : View.INVISIBLE))
                        .start();
            }
        });
    }
}
