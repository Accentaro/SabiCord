package app.sabicord;

import android.app.Activity;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.Animation;
import android.view.animation.Transformation;

import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.TreeSelector;
import app.sabicord.motion.Motion;
import app.sabicord.plugins.Events;

/** Presents the mounted Phoenix picker using one position for presses, drags and interrupted settles. */
final class ExpressionMotion {
    enum Action { PASS, CANCEL_CHILD, CONSUME }

    private static final String BUTTON = "composer.expressions", PANEL = "xp-sheet";
    private static final String SEARCH = "expression.search";
    private final NodeTree tree;
    private final Events events;
    private final TreeSelector button = new TreeSelector(BUTTON);
    private final Motion.Axis axis = new Motion.Axis(this::draw);
    private final Offset panelOffset = new Offset();
    private final int[] location = new int[2];
    private volatile View root;
    private View panel;
    private Activity owner;
    private final View.OnAttachStateChangeListener lifecycle = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) {}

        @Override public void onViewDetachedFromWindow(View view) {
            if (root != view) return;
            reset();
            clearGesture();
            view.removeOnAttachStateChangeListener(this);
            root = null;
            owner = null;
        }
    };
    private Motion.Drag gesture;
    private int direction;
    private float range, start, delta, requested, releasedVelocity;
    private boolean pending, waitingForBack, released;
    private long releaseTime;
    private volatile ViewTreeObserver observer;
    private final java.util.concurrent.atomic.AtomicBoolean observationQueued = new java.util.concurrent.atomic.AtomicBoolean();
    private final ViewTreeObserver.OnPreDrawListener onDraw = this::beforeDraw;
    private volatile HostViews views;

    ExpressionMotion(NodeTree tree, Events events) {
        this.tree = tree;
        this.events = events;
    }

    void observe(HostViews hostViews) {
        views = hostViews;
        if (root == null || observer != null) return;
        synchronized (tree) {
            if (tree.find(PANEL).isEmpty() && tree.find(SEARCH).isEmpty()) return;
        }
        View decor = root;
        if (decor != null && observationQueued.compareAndSet(false, true)) decor.post(() -> {
            observationQueued.set(false);
            if (root == decor && observer == null && decor.isAttachedToWindow()) watch();
        });
    }

    void bind(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        if (root == decor) return;
        reset();
        clearGesture();
        if (root != null) root.removeOnAttachStateChangeListener(lifecycle);
        owner = activity;
        root = decor;
        decor.addOnAttachStateChangeListener(lifecycle);
        if (views != null) observe(views);
    }

    void finishInlinePick() {
        View decor = root;
        if (decor == null) return;
        decor.post(() -> {
            if (root == decor && panel != null && panel == live(PANEL) && !waitingForBack) settle(false, 0);
        });
    }

    /** A consumed first move is delivered to the child as ACTION_CANCEL by the activity hook. */
    Action touch(Activity activity, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            clearGesture();
            bind(activity);
            if (views == null || waitingForBack) return Action.PASS;
            View buttonView = live(BUTTON);
            View visiblePanel = livePicker();
            boolean onComposer = visiblePanel == null && buttonView != null && inRow(buttonView, event.getRawY());
            View search = live(SEARCH);
            boolean onHeader = visiblePanel != null && event.getRawY() >= top(visiblePanel) + panelOffset.y
                    && event.getRawY() < (search == null ? top(visiblePanel) + buttonHeight(buttonView)
                    : top(search) + search.getHeight()) + panelOffset.y;
            // An in-flight picker can be grabbed even if the composer moves between hit testing and touch dispatch.
            boolean onMovingPicker = panel != null && axis.settling() && event.getRawY()
                    >= top(panel);
            boolean onMountingPicker = pending && buttonView != null
                    && event.getRawY() >= top(root) + root.getHeight() / 2f;
            if (!onComposer && !onHeader && !onMovingPicker && !onMountingPicker) return Action.PASS;
            direction = visiblePanel == null ? -1 : 1;
            if (onMovingPicker || onMountingPicker) direction = 0;
            gesture = new Motion.Drag(root, event);
            if (onComposer) root.requestUnbufferedDispatch(event);
            return Action.PASS;
        }
        if (gesture == null) return Action.PASS;
        boolean consumed = gesture.claimed();
        if (!gesture.valid(event) || action == MotionEvent.ACTION_CANCEL) {
            clearGesture();
            if (consumed) release(0);
            return consumed ? Action.CONSUME : Action.PASS;
        }
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) delta = gesture.update(event);
        if (!consumed && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
            int classified = gesture.classify(event, delta, direction, direction < 0 && panel == null && !pending);
            if (classified < 0) clearGesture();
            if (classified <= 0) {
                if (action == MotionEvent.ACTION_UP) clearGesture();
                return Action.PASS;
            }
            axis.interrupt();
            start = panel == null ? (pending ? requested : 0) : axis.position();
            released = false;
            moveDrag();
            if (panel == null && !pending) {
                pending = true;
                watch();
                if (!events.emit(button, "press")) pending = false;
            }
            if (action == MotionEvent.ACTION_UP) {
                float velocity = -gesture.releaseVelocity(event);
                clearGesture();
                release(velocity);
            }
            return Action.CANCEL_CHILD;
        }
        if (consumed) moveDrag();
        if (action == MotionEvent.ACTION_UP) {
            float velocity = -gesture.releaseVelocity(event);
            clearGesture();
            if (consumed) release(velocity);
        }
        return consumed ? Action.CONSUME : Action.PASS;
    }

    private void moveDrag() {
        requested = Math.max(0, start - delta);
        if (panel != null) axis.move(Motion.clamp(requested, range));
    }

    private boolean beforeDraw() {
        View next = isVisible(panel) ? panel : livePicker();
        if (next == null) {
            if (panel != null || !pending || !root.hasWindowFocus()) reset();
            return true;
        }
        if (panel == next) return true;
        panel = next;
        range = Math.max(1, top(root) + root.getHeight() - top(panel));
        boolean swiping = pending;
        pending = false;
        if (swiping) {
            axis.move(Motion.clamp(requested, range));
            if (released) {
                boolean open = Motion.openAfterRelease(axis.position(), range, releasedVelocity);
                long elapsed = open && Motion.isFling(releasedVelocity, range)
                        ? SystemClock.uptimeMillis() - releaseTime : 0;
                settle(open, releasedVelocity, elapsed);
            }
        } else {
            axis.move(Motion.enabled() ? 0 : range);
            axis.settlePicker(range, 0, range, 0, () -> {});
        }
        return true;
    }

    private void release(float velocity) {
        if (panel == null) {
            released = true;
            releasedVelocity = velocity;
            releaseTime = SystemClock.uptimeMillis();
            return;
        }
        boolean open = Motion.openAfterRelease(axis.position(), range, velocity);
        settle(open, velocity);
    }

    private void settle(boolean open, float velocity) {
        settle(open, velocity, 0);
    }

    private void settle(boolean open, float velocity, long elapsed) {
        axis.settlePicker(open ? range : 0, velocity, range, elapsed, () -> {
            if (open || livePicker() != panel) return;
            if (!owner.hasWindowFocus()) {
                axis.move(range);
                return;
            }
            waitingForBack = true;
            owner.onBackPressed();
        });
    }

    private void draw(float position) {
        if (panel == null) return;
        float hidden = 1 - position / range;
        panelOffset.apply(panel, hidden * range);
    }

    private void clearGesture() {
        if (gesture != null) gesture.recycle();
        gesture = null;
    }

    private void watch() {
        if (observer != null) return;
        observer = root.getViewTreeObserver();
        observer.addOnPreDrawListener(onDraw);
        root.invalidate();
    }

    private void reset() {
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(onDraw);
        observer = null;
        if (panel != null && panel.getAnimation() == panelOffset) panel.clearAnimation();
        axis.interrupt();
        panel = null;
        panelOffset.y = 0;
        pending = waitingForBack = released = false;
    }

    private View live(String semantic) {
        if (views == null || root == null) return null;
        synchronized (tree) {
            for (NodeTree.Node node : tree.find(semantic)) {
                View view = views.get(node.id);
                if (isVisible(view)) return view;
            }
        }
        return null;
    }

    private View livePicker() {
        View inline = live(PANEL);
        if (inline != null || views == null || root == null) return inline;
        synchronized (tree) {
            for (NodeTree.Node search : tree.find(SEARCH)) {
                // The reaction picker uses the same search view under a native sheet rather than xp-layer.
                for (NodeTree.Node child = search, parent = tree.get(child.parent); parent != null;
                        child = parent, parent = tree.get(parent.parent)) {
                    if (!"sheet".equals(parent.type)) continue;
                    View content = views.get(child.id);
                    if (isVisible(content)) return content;
                    break;
                }
            }
        }
        return null;
    }

    private boolean isVisible(View view) {
        if (view == null || !view.isAttachedToWindow() || view.getRootView() != root || !view.isShown()
                || view.getWidth() == 0 || view.getHeight() == 0) return false;
        view.getLocationOnScreen(location);
        int left = location[0], top = location[1];
        root.getLocationOnScreen(location);
        return left < location[0] + root.getWidth() && left + view.getWidth() > location[0]
                && top < location[1] + root.getHeight() && top + view.getHeight() > location[1];
    }

    private int top(View view) {
        view.getLocationOnScreen(location);
        return location[1];
    }

    private boolean inRow(View view, float y) {
        float top = top(view);
        return y >= top && y < top + view.getHeight();
    }

    private int buttonHeight(View view) { return view == null ? 96 : view.getHeight() * 2; }

    /** A drawing offset composes with Phoenix's transforms without writing its translation property. */
    private static final class Offset extends Animation {
        private float y;

        Offset() { setFillAfter(true); }

        void apply(View view, float value) {
            if (y == value && (value == 0 || view.getAnimation() == this)) return;
            y = value;
            if (value == 0) {
                if (view.getAnimation() == this) view.clearAnimation();
                return;
            }
            if (view.getAnimation() != this) view.setAnimation(this);
            if (view.getParent() instanceof View) ((View) view.getParent()).invalidate();
            view.invalidate();
        }

        @Override public boolean getTransformation(long time, Transformation transform) {
            transform.getMatrix().setTranslate(0, y);
            return false;
        }
    }
}
