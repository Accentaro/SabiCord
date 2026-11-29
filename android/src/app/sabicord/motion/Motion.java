package app.sabicord.motion;

import android.animation.ValueAnimator;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewPropertyAnimator;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

public final class Motion {
    private static final float ENTER_X = .22f, ENTER_Y = .08f, EXIT_X = .24f, EXIT_Y = 1f;
    private static final PathInterpolator EASE = new PathInterpolator(ENTER_X, ENTER_Y, EXIT_X, EXIT_Y);

    private Motion() {}

    public static boolean enabled() { return ValueAnimator.areAnimatorsEnabled(); }

    static void writeCurve(app.sabicord.bridge.Batch batch, int at) {
        batch.put32(at, Float.floatToIntBits(ENTER_X));
        batch.put32(at + 4, Float.floatToIntBits(ENTER_Y));
        batch.put32(at + 8, Float.floatToIntBits(EXIT_X));
        batch.put32(at + 12, Float.floatToIntBits(EXIT_Y));
    }

    public static ViewPropertyAnimator transition(View view, long duration) {
        return transition(view, duration, EASE);
    }

    public static ViewPropertyAnimator transition(View view, long duration, Interpolator easing) {
        return view.animate().setInterpolator(easing).setDuration(enabled() ? duration : 0);
    }

    static void enterMenu(View view) {
        android.view.animation.AnimationSet entrance = new android.view.animation.AnimationSet(true);
        entrance.addAnimation(new android.view.animation.AlphaAnimation(0f, 1f));
        entrance.addAnimation(new android.view.animation.ScaleAnimation(.97f, 1f, .97f, 1f,
                android.view.animation.Animation.RELATIVE_TO_SELF, .5f,
                android.view.animation.Animation.RELATIVE_TO_SELF, 0f));
        entrance.setInterpolator(EASE);
        entrance.setDuration(195);
        view.startAnimation(entrance);
    }

    static void moveRow(View view, int previousOffset) {
        android.view.animation.TranslateAnimation movement =
                new android.view.animation.TranslateAnimation(0, 0, previousOffset, 0);
        movement.setDuration(240);
        movement.setInterpolator(EASE);
        view.startAnimation(movement);
    }

    public static float clamp(float value, float limit) { return Math.max(0, Math.min(limit, value)); }

    /** One interruptible, critically damped axis. Drag writes its position directly. */
    public static final class Axis {
        private static final int SETTLE_MS = 340;
        @FunctionalInterface
        public interface Renderer { void draw(float position); }

        private final Renderer render;
        private ValueAnimator animator;
        private float position;

        public Axis(Renderer render) { this.render = render; }
        public float position() { return position; }
        public boolean settling() { return animator != null; }
        public void move(float position) {
            this.position = position;
            render.draw(position);
        }
        public void interrupt() {
            if (animator == null) return;
            ValueAnimator previous = animator;
            animator = null;
            previous.cancel();
        }
        public void settle(float destination, float velocity, float range, Runnable finish) {
            settle(destination, velocity, range, 0, SETTLE_MS, 19f, finish);
        }

        public void settlePicker(float destination, float velocity, float range, long elapsedMs, Runnable finish) {
            // Keep the first part of the slide visible even when Phoenix needed longer to mount the sheet.
            settle(destination, velocity, range, Math.min(elapsedMs, 48), 420, 16f, finish);
        }

        private void settle(float destination, float velocity, float range, long elapsedMs, int duration,
                float rate, Runnable finish) {
            interrupt();
            float start = position, distance = destination - start;
            if (!enabled() || Math.abs(distance) < 1f) {
                move(destination);
                finish.run();
                return;
            }
            // Bound initial velocity towards the endpoint to keep the spring monotonic.
            float initialRate = clamp(velocity / distance, rate);
            // A view mounted after release joins the spring in progress, with some motion still visible.
            int elapsed = (int) elapsedMs;
            if (elapsed > 0) move(springPosition(start, distance, rate, initialRate, elapsed, range));
            ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
            animator = next;
            next.setDuration(duration - elapsed);
            next.setInterpolator(new android.view.animation.LinearInterpolator());
            next.addUpdateListener(frame -> {
                float fraction = frame.getAnimatedFraction();
                if (fraction < 1f) {
                    float timeMs = elapsed + fraction * (duration - elapsed);
                    move(springPosition(start, distance, rate, initialRate, timeMs, range));
                }
            });
            next.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    if (animator != next) return;
                    animator = null;
                    move(destination);
                    finish.run();
                }
            });
            next.start();
        }

        private static float springPosition(float start, float distance, float rate, float initialRate,
                float timeMs, float range) {
            float time = timeMs / 1000f;
            float progress = 1f - (1f + (rate - initialRate) * time) * (float) Math.exp(-rate * time);
            return clamp(start + distance * progress, range);
        }
    }

    public static final class Drag {
        private final int pointer, slop, maxVelocity;
        private final float startX, startY;
        private final VelocityTracker tracker = VelocityTracker.obtain();
        private boolean claimed;

        public Drag(View view, MotionEvent down) {
            ViewConfiguration configuration = ViewConfiguration.get(view.getContext());
            pointer = down.getPointerId(0);
            slop = configuration.getScaledTouchSlop();
            maxVelocity = configuration.getScaledMaximumFlingVelocity();
            startX = down.getRawX();
            startY = down.getRawY();
            tracker.addMovement(down);
        }

        public boolean valid(MotionEvent event) {
            return event.getPointerCount() == 1 && event.getPointerId(0) == pointer;
        }

        public float update(MotionEvent event) {
            tracker.addMovement(event);
            return event.getRawY() - startY;
        }

        /** Returns 1 to claim, -1 to yield to another gesture, or 0 while undecided. */
        public int classify(MotionEvent event, float delta, int direction) {
            return classify(event, delta, direction, false);
        }

        public int classify(MotionEvent event, float delta, int direction, boolean quickOpen) {
            float sideways = Math.abs(event.getRawX() - startX);
            long age = event.getEventTime() - event.getDownTime();
            // A first, strongly vertical movement can start mounting before a fast flick clears full touch slop.
            boolean early = quickOpen && delta <= -slop / 2f && -delta >= sideways * 2f
                    && -delta * 16f >= Math.max(1, age) * slop;
            if (!early && Math.max(sideways, Math.abs(delta)) <= slop) return 0;
            if (Math.abs(delta) <= sideways || delta * direction < 0
                    || age >= ViewConfiguration.getLongPressTimeout()) return -1;
            claimed = true;
            return 1;
        }

        public boolean claimed() { return claimed; }
        public float velocity() {
            tracker.computeCurrentVelocity(1000, maxVelocity);
            return tracker.getYVelocity(pointer);
        }

        public float releaseVelocity(MotionEvent up) {
            float measured = velocity();
            long duration = up.getEventTime() - up.getDownTime();
            if (duration <= 0 || duration > 125) return measured;
            float delta = up.getRawY() - startY;
            if (Math.abs(delta) <= slop || measured * delta < 0) return measured;
            // A brief swipe can finish between touch samples, leaving the tracker with a low release estimate.
            float average = delta * 1000f / duration;
            return Math.abs(average) > Math.abs(measured)
                    ? Math.copySign(Math.min(Math.abs(average), maxVelocity), average) : measured;
        }

        public void recycle() { tracker.recycle(); }
    }

    public static boolean openAfterRelease(float position, float range, float velocity) {
        if (isFling(velocity, range)) return velocity > 0;
        return position + velocity * .16f >= range / 2f;
    }

    public static boolean isFling(float velocity, float range) { return Math.abs(velocity) > range * 1.5f; }
}
