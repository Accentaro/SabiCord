package app.sabicord;

import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.Props;

import java.util.HashMap;
import java.util.Map;

/** The inline picker is already an overlay. Keep its height out of the chat column's keyboard slot. */
final class ExpressionOverlay implements OpVisitor {
    // Phoenix 357200 leaves 10 dp at the bottom of the composer in expression mode.
    private static final float EXPRESSION_BOTTOM_SPACE = 10;

    private static final class Slot {
        float restingHeight = Float.POSITIVE_INFINITY;
        boolean overridden;
        Batch updated;
        int heightOffset;
    }

    private final NodeTree tree;
    private final int height, background;
    private final Map<Integer, Slot> slots = new HashMap<>();
    private int maskedBackdrop;
    private Batch backdropUpdate;
    private volatile float footerInset;

    ExpressionOverlay(NodeTree tree) {
        this.tree = tree;
        height = tree.propertyId("height");
        background = tree.propertyId("background");
    }

    void readInsets(View decor) {
        WindowInsets insets = decor.getRootWindowInsets();
        if (insets == null) return;
        int bottom = Build.VERSION.SDK_INT >= 30
                ? insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
                : insets.getStableInsetBottom();
        footerInset = Math.max(0, bottom / decor.getResources().getDisplayMetrics().density - EXPRESSION_BOTTOM_SPACE);
    }

    @Override public void valueEnd(Batch batch, int id, int prop, int tag, int at, int end, boolean portable) {
        if (prop == background && id == maskedBackdrop) backdropUpdate = batch;
        if (prop != height || tag != 5) return;
        Slot state = slots.get(id);
        if (state != null) {
            state.updated = batch;
            state.heightOffset = at;
        }
    }

    @Override public void deleted(int[] ids) {
        for (int id : ids) {
            slots.remove(id);
            if (id == maskedBackdrop) maskedBackdrop = 0;
        }
    }

    @Override public void end(Batch batch) {
        if (height < 0) return;
        if (background >= 0) {
            for (NodeTree.Node backdrop : tree.find("xp-backdrop")) {
                if (maskedBackdrop != backdrop.id || backdropUpdate == batch) {
                    // Keep Phoenix's outside-touch routing while removing its tint from the stationary chat.
                    batch.append(new OpWriter().update(backdrop.id, new Props().setInteger(background, 0, 3)));
                    maskedBackdrop = backdrop.id;
                }
            }
        }
        backdropUpdate = null;
        var layers = tree.find("xp-layer");
        for (NodeTree.Node slot : tree.find("keyboard-slot")) {
            NodeTree.Node column = tree.get(slot.parent);
            if (column == null) continue;
            boolean picker = false;
            for (NodeTree.Node layer : layers) picker |= layer.parent == column.parent;
            float nativeHeight = slot.decimal(height, 0);
            Slot state = slots.computeIfAbsent(slot.id, ignored -> new Slot());
            boolean updated = state.updated == batch;
            state.updated = null;
            float overlayHeight = state.restingHeight + footerInset;
            if (picker && nativeHeight > overlayHeight) {
                if (updated) batch.put64(state.heightOffset, Double.doubleToLongBits(overlayHeight));
                else if (!state.overridden) batch.append(new OpWriter().update(slot.id, new Props().setDouble(height, overlayHeight)));
                state.overridden = true;
            } else if (updated || !state.overridden) {
                // The idle slot includes the bottom system inset. A transient zero at startup is not its final size.
                if (!picker && nativeHeight >= 0 && nativeHeight <= 64) state.restingHeight = nativeHeight;
                state.overridden = false;
            }
        }
    }
}
