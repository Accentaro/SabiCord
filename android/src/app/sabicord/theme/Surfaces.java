package app.sabicord.theme;

import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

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
    private volatile HostViews hostViews;
    private final AtomicBoolean redrawQueued = new AtomicBoolean();

    private final Set<Long> stockSurfaces = new HashSet<>();
    private final Map<Integer, String> types = new HashMap<>();
    private final Map<Integer, Integer> parentOf = new HashMap<>();
    private final Map<Integer, Long> surfaces = new HashMap<>();
    private final Map<Integer, View> applied = new HashMap<>();

    public Surfaces(PropTable props) {
        backgroundProp = props.id("background");
        Stock stock = Stock.get();
        for (int base = 0; base < Stock.BASES.length; base++) {
            for (String token : ThemeCompiler.SURFACE_TOKENS) {
                Long colour = stock.resolve(token, base);
                if (colour != null) stockSurfaces.add(colour);
            }
        }
    }

    public void setTheme(CompiledTheme theme) {
        this.theme = theme;
        requestRedraw();
    }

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
        if (!topLevel || prop != backgroundProp) return;
        Long colour = tag == 4 ? OpWalker.readI64(batch.bytes(), at) : null;
        if (colour != null && stockSurfaces.contains(colour)) surfaces.put(node, colour);
        else surfaces.remove(node);
    }

    // ---- to the host's views (main thread) ------------------------------------------------------------------------

    /** After the host applied a batch: make sure every surface view shows the artwork. */
    public void apply(HostViews views) {
        hostViews = views;
        if (theme.art != null) requestRedraw();
    }

    private void requestRedraw() {
        if (redrawQueued.compareAndSet(false, true)) main.post(() -> {
            redrawQueued.set(false);
            refresh();
        });
    }

    private void refresh() {
        HostViews views = hostViews;
        if (views == null) return;
        CompiledTheme current = theme;
        Map<Integer, Integer> pending = new HashMap<>();
        if (current.art != null) synchronized (this) {
            for (Map.Entry<Integer, Long> entry : surfaces.entrySet()) {
                long stock = entry.getValue();
                if (!current.surfaces.contains(stock) || insideList(entry.getKey())) continue;
                Long themed = current.map("bg", stock);
                pending.put(entry.getKey(), (int) (themed == null ? stock : themed));
            }
        }
        applied.entrySet().removeIf(entry -> {
            View view = entry.getValue();
            if (pending.containsKey(entry.getKey()) && views.get(entry.getKey()) == view) return false;
            Drawable background = view.getBackground();
            if (background instanceof ArtworkDrawable) view.setBackground(((ArtworkDrawable) background).original);
            return true;
        });
        int floor = current.token("BACKGROUND_BASE_LOWEST", 0xff000000) | 0xff000000;
        pending.forEach((id, overlay) -> {
            View view = views.get(id);
            if (view == null) return;
            Drawable background = view.getBackground();
            if (background instanceof ArtworkDrawable) {
                ArtworkDrawable artwork = (ArtworkDrawable) background;
                if (artwork.theme == current && artwork.overlay == overlay) return;
                background = artwork.original;
            }
            view.setBackground(new ArtworkDrawable(current, view, background, floor, overlay));
            applied.put(id, view);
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
