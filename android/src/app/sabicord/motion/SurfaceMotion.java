package app.sabicord.motion;

import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;

/** Adds motion to the menu content and channel rows whose layout Phoenix changes in place. */
public final class SurfaceMotion {
    private final NodeTree tree;
    private final int expanded;
    private final Rect bounds = new Rect();
    private final int[] location = new int[2];
    private final AtomicBoolean menuQueued = new AtomicBoolean();
    private volatile int lastMenu;
    private CategoryChange category;
    private float downX, downY;

    public SurfaceMotion(NodeTree tree) {
        this.tree = tree;
        expanded = tree.propertyId("accessibilityExpanded");
    }

    public void observe(HostViews views) {
        int id;
        synchronized (tree) {
            var menus = tree.find("message.actions.root");
            if (menus.isEmpty()) { lastMenu = 0; return; }
            id = menus.get(menus.size() - 1).id;
        }
        if (id == lastMenu || !Motion.enabled() || !menuQueued.compareAndSet(false, true)) return;
        View menu = views.get(id);
        if (menu == null) { menuQueued.set(false); return; }
        menu.post(() -> {
            menuQueued.set(false);
            if (menu.isShown() && menu.isAttachedToWindow() && id != lastMenu) {
                lastMenu = id;
                Motion.enterMenu(menu);
            }
        });
    }

    public void touch(MotionEvent event, HostViews views) {
        if (views == null || !Motion.enabled()) return;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getRawX();
            downY = event.getRawY();
            category = null;
            synchronized (tree) {
                for (NodeTree.Node node : tree.find("navigation.category", true)) {
                    View row = views.get(node.id);
                    if (row == null || !row.isShown() || !row.getGlobalVisibleRect(bounds)
                            || !bounds.contains((int) downX, (int) downY)) continue;
                    NodeTree.Node wrapper = tree.get(node.parent);
                    NodeTree.Node list = wrapper == null ? null : tree.get(wrapper.parent);
                    NodeTree.Property state = node.props.get(expanded);
                    if (list != null && "list".equals(list.type) && state != null)
                        category = new CategoryChange(views, row, node, list, state.tag);
                    break;
                }
            }
        } else if (action == MotionEvent.ACTION_CANCEL) category = null;
        else if (action == MotionEvent.ACTION_UP && category != null) {
            CategoryChange change = category;
            category = null;
            int slop = android.view.ViewConfiguration.get(change.row.getContext()).getScaledTouchSlop();
            if (Math.abs(event.getRawX() - downX) <= slop && Math.abs(event.getRawY() - downY) <= slop) change.watch();
        }
    }

    private final class CategoryChange implements ViewTreeObserver.OnPreDrawListener {
        private final HostViews views;
        private final View row;
        private final NodeTree.Node node, list;
        private final int before;
        private final Map<Integer, Integer> offsets = new HashMap<>();
        private ViewTreeObserver observer;

        CategoryChange(HostViews views, View row, NodeTree.Node node, NodeTree.Node list, int before) {
            this.views = views;
            this.row = row;
            this.node = node;
            this.list = list;
            this.before = before;
            for (int id : list.children) {
                View child = views.get(id);
                if (child != null && child.isShown() && child.getGlobalVisibleRect(bounds)) offsets.put(id, relativeTop(child));
            }
        }

        void watch() {
            observer = row.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
            row.postDelayed(this::remove, 1000);
        }

        private void remove() {
            if (observer.isAlive()) observer.removeOnPreDrawListener(this);
        }

        @Override public boolean onPreDraw() {
            synchronized (tree) {
                if (!row.isAttachedToWindow() || tree.get(node.id) != node) { remove(); return true; }
                NodeTree.Property state = node.props.get(expanded);
                if (state == null || state.tag == before) return true;
                remove();
                for (int id : list.children) {
                    View child = views.get(id);
                    Integer previous = offsets.get(id);
                    if (previous == null || child == null || !child.isShown()) continue;
                    int delta = previous - relativeTop(child);
                    if (delta != 0) Motion.moveRow(child, delta);
                }
            }
            return true;
        }

        private int relativeTop(View child) {
            child.getLocationOnScreen(location);
            int y = location[1];
            row.getLocationOnScreen(location);
            return y - location[1];
        }
    }
}
