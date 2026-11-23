package app.sabicord.theme;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.PropTable;

/**
 * Gives the theme's background artwork to the app's base surfaces.
 *
 * Phoenix keeps earlier screens mounted under the current one and lays some surfaces over scrolling content (the
 * server header over the channel list), relying on surfaces being opaque. So instead of making them see-through, each
 * base surface keeps an opaque background that paints the part of the artwork behind it ({@link ArtworkDrawable}).
 * Neighbouring surfaces line up into one picture and nothing underneath shows through. Guest ops are not changed.
 *
 * The op stream decides which nodes are base surfaces, by the stock colour the guest gives them (read before it is
 * remapped: this visitor must run before {@link Recolour}).
 */
public final class Surfaces implements OpVisitor {
    private final int backgroundProp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile CompiledTheme theme = CompiledTheme.NONE;

    private final Map<Integer, String> types = new HashMap<>();
    private final Map<Integer, Integer> parentOf = new HashMap<>();
    private final Map<Integer, Long> surfaces = new HashMap<>();

    public Surfaces(PropTable props) { backgroundProp = props.id("background"); }

    public void setTheme(CompiledTheme theme) { this.theme = theme; }

    private boolean active() { return theme.art != null; }

    // ---- from the op stream (guest thread) ------------------------------------------------------------------------

    @Override
    public synchronized void create(int id, String type, int propsStart) { types.put(id, type); }

    @Override
    public synchronized void children(int parent, int[] ids) { for (int id : ids) parentOf.put(id, parent); }

    @Override
    public synchronized void inserted(int parent, int[] ids) { for (int id : ids) parentOf.put(id, parent); }

    @Override
    public synchronized void deleted(int[] ids) {
        for (int id : ids) {
            surfaces.remove(id);
            types.remove(id);
            parentOf.remove(id);
        }
    }

    @Override
    public synchronized void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (!topLevel || prop != backgroundProp || tag != 4 || !active()) return;
        long colour = OpWalker.readI64(batch.bytes(), at);
        if (theme.surfaces.contains(colour)) surfaces.put(node, colour);
        else surfaces.remove(node);
    }

    // ---- to the host's views (main thread) ------------------------------------------------------------------------

    /** After the host applied a batch: make sure every surface view shows the artwork. */
    public void apply(HostViews views) {
        CompiledTheme current = theme;
        Bitmap art = current.art;
        if (art == null) return;
        List<int[]> pending = new ArrayList<>();
        synchronized (this) {
            for (Map.Entry<Integer, Long> entry : surfaces.entrySet()) {
                if (insideList(entry.getKey())) continue;
                Long themed = current.map("bg", entry.getValue());
                long overlay = themed == null ? entry.getValue() : themed;
                pending.add(new int[] {entry.getKey(), (int) overlay});
            }
        }
        int floor = current.token("BACKGROUND_BASE_LOWEST", 0xff000000) | 0xff000000;
        main.post(() -> {
            for (int[] surface : pending) {
                View view = views.get(surface[0]);
                if (view == null || view.getBackground() instanceof ArtworkDrawable) continue;
                view.setBackground(new ArtworkDrawable(art, view, current.artOpacity, floor, surface[1]));
            }
        });
    }

    /** List rows move by scrolling without being redrawn, so a slice painted into them would drift out of place. */
    private boolean insideList(int id) {
        Integer parent = parentOf.get(id);
        for (int depth = 0; parent != null && depth < 40; depth++) {
            if ("list".equals(types.get(parent))) return true;
            parent = parentOf.get(parent);
        }
        return false;
    }
}
