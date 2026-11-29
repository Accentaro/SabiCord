package app.sabicord.plugins;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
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

/** Applies motion and inherited appearance to owned views after Phoenix lays them out. */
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

    private static final class Background {
        final int template;
        Drawable source, copy;

        Background(int template) { this.template = template; }
    }

    /** Phoenix's composed button background includes runtime layers absent from the clone's wire props. */
    private static final class InheritedBackground extends Drawable {
        private final Drawable source;

        InheritedBackground(Drawable source) { this.source = source; }

        @Override
        public void draw(Canvas canvas) {
            Rect from = source.getBounds(), to = getBounds();
            if (from.isEmpty() || to.isEmpty()) return;
            int saved = canvas.save();
            canvas.translate(to.left, to.top);
            canvas.scale((float) to.width() / from.width(), (float) to.height() / from.height());
            canvas.translate(-from.left, -from.top);
            source.draw(canvas);
            canvas.restoreToCount(saved);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public void getOutline(Outline outline) { source.getOutline(outline); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private final Map<Integer, Target> targets = new ConcurrentHashMap<>();
    private final Map<Integer, Shift> shifts = new ConcurrentHashMap<>();
    private final Map<Integer, Background> backgroundSources = new ConcurrentHashMap<>();
    private final Map<Integer, Applied> applied = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean pending = new AtomicBoolean();
    private final AtomicBoolean backgroundPending = new AtomicBoolean();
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
        backgroundSources.remove(id);
    }

    void inheritBackground(int id, int source) {
        backgroundSources.put(id, new Background(source));
    }

    void shift(int id, float offset, Timing timing) {
        if (timing.duration != 0 && offset != 0 && app.sabicord.motion.Motion.enabled()) shifts.put(id, new Shift(offset, timing));
    }

    void apply(HostViews hostViews) {
        views = hostViews;
        if (!backgroundSources.isEmpty() && backgroundPending.compareAndSet(false, true)) {
            main.post(() -> {
                backgroundPending.set(false);
                syncBackgrounds(hostViews);
            });
        }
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
            app.sabicord.motion.Motion.transition(view, shift.timing.duration, shift.timing.easing).translationX(0f).start();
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
            if (last == null || last.view != view || target.timing.duration == 0 || !app.sabicord.motion.Motion.enabled()) {
                view.setAlpha(alpha);
                view.setScaleX(scale);
                view.setScaleY(scale);
                view.setVisibility(target.visible ? View.VISIBLE : View.INVISIBLE);
            } else {
                view.setVisibility(View.VISIBLE);
                app.sabicord.motion.Motion.transition(view, target.timing.duration, target.timing.easing)
                        .alpha(alpha).scaleX(scale).scaleY(scale)
                        .withEndAction(() -> view.setVisibility(target.visible ? View.VISIBLE : View.INVISIBLE))
                        .start();
            }
        });
    }

    private void syncBackgrounds(HostViews hostViews) {
        backgroundSources.forEach((id, background) -> {
            View template = hostViews.get(background.template);
            View clone = hostViews.get(id);
            if (template == null || clone == null || template.isPressed()) return;
            Drawable source = template.getBackground();
            if (source == null) return;
            if (source == background.source && clone.getBackground() == background.copy) {
                background.copy.invalidateSelf();
                return;
            }
            Drawable copy = new InheritedBackground(source);
            clone.setBackground(copy);
            background.source = source;
            background.copy = copy;
        });
    }
}
