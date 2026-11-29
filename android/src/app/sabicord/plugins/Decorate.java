package app.sabicord.plugins;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.TreeSelector;

/** Owns host-view background layers and restores the guest drawable when the last layer goes away. */
public final class Decorate {
    static final class Style {
        final Integer color;
        final float dim, blur, opacity, radius;

        Style(JSONObject options) {
            this(options.has("color") ? options.optInt("color") : null, options.optDouble("dim", 0),
                    options.optDouble("blur", 0), options.optDouble("opacity", 1), (float) options.optDouble("radius"));
        }

        Style(Integer color, double dim, double blur, double opacity, float radius) {
            this.color = color;
            this.dim = unit(dim);
            this.blur = (float) Math.max(0, Math.min(40, blur));
            this.opacity = unit(opacity);
            this.radius = radius;
        }

        private static float unit(double value) { return (float) Math.max(0, Math.min(1, value)); }
    }

    private static final class Layer {
        final String owner;
        final TreeSelector selector;
        final Style style;
        final Integer wallpaperFloor;
        volatile Bitmap image;
        volatile boolean ready;

        Layer(String owner, TreeSelector selector, Style style, boolean ready, Integer wallpaperFloor) {
            this.owner = owner;
            this.selector = selector;
            this.style = style;
            this.ready = ready;
            this.wallpaperFloor = wallpaperFloor;
        }
    }

    private static final class Target {
        final Layer layer;
        final int color;
        final float radius, border;

        Target(Layer layer, int color, float radius, float border) {
            this.layer = layer;
            this.color = color;
            this.radius = radius;
            this.border = border;
        }

        boolean matches(Target other) {
            return other != null && layer == other.layer && color == other.color && radius == other.radius && border == other.border;
        }
    }

    private static final class Applied {
        final View view;
        final Target target;
        final DecorationDrawable.Background drawable;

        Applied(View view, Target target, DecorationDrawable.Background drawable) {
            this.view = view;
            this.target = target;
            this.drawable = drawable;
        }

        void restore() {
            if (view.getBackground() == drawable) view.setBackground(drawable.base);
        }
    }

    private final NodeTree tree;
    private final Diagnostics diagnostics;
    private final int color, radius, border;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Executor images = Executors.newSingleThreadExecutor(task -> new Thread(task, "sabicord-decoration"));
    private final Map<Integer, Layer> layers = new LinkedHashMap<>();
    private final Map<Integer, Applied> applied = new HashMap<>();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final Runnable redraw = () -> {
        pending.set(false);
        refresh();
    };
    private volatile HostViews views;
    private volatile boolean active;
    private int nextId;

    public Decorate(NodeTree tree, PropTable props, Diagnostics diagnostics) {
        this.tree = tree;
        this.diagnostics = diagnostics;
        color = props.id("background");
        radius = props.id("radius");
        border = props.id("borderWidth");
    }

    public int add(String owner, TreeSelector selector, JSONObject options, File image) {
        Layer layer = new Layer(owner, selector, new Style(options), image == null, null);
        int id = register(layer);
        if (image == null) requestRedraw();
        else images.execute(() -> {
            try {
                layer.image = DecorationDrawable.load(image.getPath(), layer.style.blur);
                layer.ready = layer.image != null;
                if (layer.ready) requestRedraw();
            } catch (RuntimeException | OutOfMemoryError error) {
                diagnostics.error("decoration image", new IllegalStateException(error.getClass().getSimpleName()));
            }
        });
        return id;
    }

    public int addArtwork(String owner, TreeSelector selector, Bitmap image, double opacity, double dim, int floor) {
        Layer layer = new Layer(owner, selector, new Style(null, dim, 0, opacity, Float.NaN), true, floor);
        layer.image = image;
        int id = register(layer);
        requestRedraw();
        return id;
    }

    public static Bitmap blur(Bitmap image, double radius) {
        return DecorationDrawable.blur(image, (float) Math.max(0, Math.min(40, radius)));
    }

    private int register(Layer layer) {
        synchronized (tree) {
            int id = ++nextId;
            layers.put(id, layer);
            active = true;
            return id;
        }
    }

    public void remove(String owner, int id) {
        synchronized (tree) {
            Layer layer = layers.get(id);
            if (layer == null || !layer.owner.equals(owner)) return;
            layers.remove(id);
            active = !layers.isEmpty();
        }
        requestRedraw();
    }

    public void apply(HostViews hostViews) {
        views = hostViews;
        if (active) requestRedraw();
    }

    private void requestRedraw() {
        if (Looper.myLooper() == Looper.getMainLooper()) refresh();
        else if (pending.compareAndSet(false, true)) main.post(redraw);
    }

    private void refresh() {
        HostViews hostViews = views;
        if (hostViews == null) return;
        Map<Integer, Target> targets = new HashMap<>();
        synchronized (tree) {
            for (Layer layer : layers.values()) {
                if (!layer.ready) continue;
                for (NodeTree.Node node : layer.selector.find(tree)) {
                    float corner = Float.isNaN(layer.style.radius) ? node.decimal(radius, 0) : layer.style.radius;
                    targets.put(node.id, new Target(layer, node.integer(color, 0xff000000), corner, node.decimal(border, 0)));
                }
            }
        }
        applied.entrySet().removeIf(entry -> {
            if (targets.containsKey(entry.getKey())) return false;
            entry.getValue().restore();
            return true;
        });
        targets.forEach((id, target) -> {
            View view = hostViews.get(id);
            if (view == null) return;
            Applied previous = applied.get(id);
            Drawable background = view.getBackground();
            boolean own = previous != null && view == previous.view && background == previous.drawable;
            if (own && target.matches(previous.target)) return;
            if (previous != null && view != previous.view) previous.restore();
            DecorationDrawable.Art art = new DecorationDrawable.Art(target.layer.style, target.layer.image,
                    target.color, target.border, target.radius, view, target.layer.wallpaperFloor);
            DecorationDrawable.Background drawable;
            if (own) {
                drawable = previous.drawable;
                drawable.setArt(art);
            } else {
                drawable = new DecorationDrawable.Background(background, art);
                view.setBackground(drawable);
            }
            applied.put(id, new Applied(view, target, drawable));
        });
    }
}
