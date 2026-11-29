package app.sabicord.theme;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;
import app.sabicord.bridge.TreeSelector;

/** Styles native switch and radio controls, including Phoenix's animated colour updates. */
public final class SwitchStyles implements OpVisitor {
    private static final int[] TRACK_PATH = {0, 1, 0};

    private final NodeTree tree;
    private final Recolour recolour;
    private final int role, checked, background, borderColor, borderWidth, worklet, translateX, scaleFactor;
    private final Set<Integer> rows = new HashSet<>();
    private final Set<Integer> updated = new HashSet<>();
    private volatile Map<Integer, Long> active = Collections.emptyMap();
    private volatile Set<Integer> thumbs = Collections.emptySet();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean pending = new AtomicBoolean();
    private final Map<Integer, Outline> outlines = new HashMap<>();
    private volatile boolean hasOutlines;

    private static final class Outline {
        final View view;
        final Drawable previous;
        final GradientDrawable ring = new GradientDrawable();
        int colour;

        Outline(View view) {
            this.view = view;
            previous = view.getForeground();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(0);
            view.setForeground(ring);
        }

        void remove() {
            if (view.getForeground() == ring) view.setForeground(previous);
        }
    }

    public SwitchStyles(NodeTree tree, PropTable props, Recolour recolour) {
        this.tree = tree;
        this.recolour = recolour;
        role = props.id("role");
        checked = props.id("accessibilityChecked");
        background = props.id("background");
        borderColor = props.id("borderColor");
        borderWidth = props.id("borderWidth");
        worklet = props.id("worklet");
        translateX = props.id("translateX");
        scaleFactor = props.id("scaleFactor");
    }

    @Override
    public void value(Batch batch, int id, int prop, int tag, int at, boolean topLevel) {
        if (!topLevel || prop != role) return;
        String name = tag == 6 ? OpWalker.readString(batch.bytes(), at) : "";
        if ("switch".equals(name) || "radio".equals(name)) rows.add(id);
        else rows.remove(id);
    }

    @Override
    public void update(int id) {
        if (active.containsKey(id)) updated.add(id);
    }

    @Override
    public void deleted(int[] ids) {
        for (int id : ids) rows.remove(id);
    }

    @Override
    public void end(Batch batch) {
        CompiledTheme theme = recolour.theme();
        int thumbBorder = theme.token("SWITCH_THUMB_BORDER_DEFAULT", 0);
        int radioIndicator = theme.token("RADIO_INDICATOR_SELECTED", 0);
        if (rows.isEmpty() && active.isEmpty()) return;
        if (active.isEmpty() && thumbBorder == 0 && radioIndicator == 0) return;
        Map<Integer, Long> next = new HashMap<>();
        Set<Integer> nextThumbs = new HashSet<>();
        for (int id : rows) {
            NodeTree.Node row = tree.get(id);
            if (row == null) continue;
            NodeTree.Property state = row.props.get(checked);
            if (state == null || (state.tag != 1 && state.tag != 2)) continue;
            boolean selected = state.tag == 2;
            if ("radio".equals(row.string(role))) {
                if (radioIndicator != 0) {
                    NodeTree.Node ring = radioRing(row, 6);
                    if (ring != null) {
                        NodeTree.Node dot = tree.get(tree.get(ring.children[0]).children[0]);
                        int fill = selected ? theme.token("RADIO_BACKGROUND_SELECTED", 0) : 0;
                        int border = theme.token(selected ? "RADIO_BORDER_SELECTED" : "RADIO_BORDER_DEFAULT", radioIndicator);
                        next.put(ring.id, paint(fill, border));
                        next.put(dot.id, paint(radioIndicator, 0));
                    }
                }
                continue;
            }
            NodeTree.Node track = TreeSelector.descend(tree, row, TRACK_PATH);
            if (track == null || track.children.length != 1 || !track.props.containsKey(worklet)
                    || !track.props.containsKey(borderWidth)) continue;
            NodeTree.Node thumb = tree.get(track.children[0]);
            if (thumb == null || !thumb.props.containsKey(translateX) || !thumb.props.containsKey(worklet)) continue;
            if (thumbBorder == 0) continue;
            String suffix = selected ? "_SELECTED_DEFAULT" : "_DEFAULT";
            next.put(track.id, paint(theme.token("SWITCH_BACKGROUND" + suffix, 0xff000000),
                    theme.token("SWITCH_BORDER" + suffix, thumbBorder)));
            next.put(thumb.id, paint(theme.token("SWITCH_THUMB_BACKGROUND" + suffix, 0xff000000), thumbBorder));
            nextThumbs.add(thumb.id);
        }
        OpWriter ops = new OpWriter();
        next.forEach((id, paint) -> {
            if (paint.equals(active.get(id)) && !updated.contains(id)) return;
            Props style = new Props().setInteger(background, paint & 0xffffffffL, 4);
            if ((paint >>> 32) != 0 && !nextThumbs.contains(id)) {
                style.setInteger(borderColor, paint >>> 32, 4).setDouble(borderWidth, 1.5);
            }
            ops.update(id, style);
        });
        for (int id : active.keySet()) {
            if (next.containsKey(id)) continue;
            NodeTree.Node node = tree.get(id);
            if (node == null) continue;
            Props style = new Props().set(background, node.props.get(background));
            if ((active.get(id) >>> 32) != 0 && !thumbs.contains(id)) {
                style.set(borderColor, node.props.get(borderColor)).set(borderWidth, node.props.get(borderWidth));
            }
            ops.update(id, style);
        }
        updated.clear();
        active = next;
        thumbs = nextThumbs;
        if (!ops.isEmpty()) batch.append(ops);
    }

    private NodeTree.Node radioRing(NodeTree.Node node, int depth) {
        if (node == null) return null;
        if (node.children.length == 1 && node.props.containsKey(borderWidth) && node.props.containsKey(worklet)) {
            NodeTree.Node container = tree.get(node.children[0]);
            if (container != null && container.children.length == 1 && container.props.containsKey(worklet)) {
                NodeTree.Node dot = tree.get(container.children[0]);
                if (dot != null && dot.props.containsKey(scaleFactor) && dot.props.containsKey(worklet)) return node;
            }
        }
        if (depth > 0) for (int child : node.children) {
            NodeTree.Node match = radioRing(tree.get(child), depth - 1);
            if (match != null) return match;
        }
        return null;
    }

    public void apply(HostViews views) {
        if ((thumbs.isEmpty() && !hasOutlines) || !pending.compareAndSet(false, true)) return;
        main.post(() -> {
            pending.set(false);
            Set<Integer> currentThumbs = thumbs;
            outlines.entrySet().removeIf(entry -> {
                if (currentThumbs.contains(entry.getKey())) return false;
                entry.getValue().remove();
                return true;
            });
            for (int id : currentThumbs) {
                View view = views.get(id);
                Long style = active.get(id);
                if (view == null || style == null) continue;
                Outline outline = outlines.get(id);
                if (outline == null || outline.view != view || view.getForeground() != outline.ring) {
                    if (outline != null) outline.remove();
                    outline = new Outline(view);
                    outlines.put(id, outline);
                }
                int colour = (int) (style >>> 32);
                if (outline.colour != colour) {
                    int stroke = Math.max(1, Math.round(1.5f * view.getResources().getDisplayMetrics().density));
                    outline.ring.setStroke(stroke, colour);
                    outline.colour = colour;
                }
            }
            hasOutlines = !outlines.isEmpty();
        });
    }

    boolean motionColor(int[] frame, int index, int property) {
        if (property != 8 && property != 10) return false;
        Long paint = active.get(frame[index]);
        if (paint == null || (property == 10 && (paint >>> 32) == 0)) return false;
        frame[index + 2] = property == 8 ? paint.intValue() : (int) (paint >>> 32);
        return true;
    }

    private static long paint(int fill, int border) {
        return ((long) border << 32) | (fill & 0xffffffffL);
    }
}
