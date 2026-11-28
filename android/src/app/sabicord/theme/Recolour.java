package app.sabicord.theme;

import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.PropTable;

/**
 * Recolours a batch in place with the active theme. Colours are i64 for opaque values and i32 for translucent ones;
 * i32 values are only treated as colours on props whose name says they are. Integer arrays (style and motion data)
 * change only on exact table matches.
 */
public final class Recolour implements OpVisitor {
    /** Which role a prop's colours play. Others use the role-less table. Seen on 356.7. */
    private static final String[][] ROLE_PROPS = {
            {"background", "bg"}, {"activeBackground", "bg"}, {"borderColor", "border"},
            {"color", "fg"}, {"tint", "fg"}, {"worklet", "bg"}, {"viewMotion", "bg"},
    };
    /** Props whose i64 values are motion data, not colours. */
    private static final String[] NOT_COLOUR = {"panWorklet", "portalSlot"};

    /** The role of each prop id that has one, and which props hold motion data: arrays, as they are asked per value. */
    private final String[] roleOf;
    private final boolean[] notColour;
    private final int worklet, viewMotion, backgroundGradient, gradientColors;
    private boolean gradientObject;
    private final long selectedRadioColour;
    private final Diagnostics diagnostics;
    private volatile CompiledTheme theme = CompiledTheme.NONE;

    public Recolour(PropTable props, Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
        worklet = props.id("worklet");
        viewMotion = props.id("viewMotion");
        backgroundGradient = props.id("backgroundGradient");
        gradientColors = props.id("colors");
        selectedRadioColour = Stock.get().raw.getOrDefault("BRAND_500", 0L);
        roleOf = new String[props.size()];
        notColour = new boolean[props.size()];
        for (String[] entry : ROLE_PROPS) {
            int id = props.id(entry[0]);
            if (id >= 0) roleOf[id] = entry[1];
        }
        for (String name : NOT_COLOUR) {
            int id = props.id(name);
            if (id >= 0) notColour[id] = true;
        }
    }

    public void setTheme(CompiledTheme theme) { this.theme = theme; }

    public CompiledTheme theme() { return theme; }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        CompiledTheme current = theme;
        if (current.isEmpty()) return;
        byte[] bytes = batch.bytes();
        if (topLevel) gradientObject = prop == backgroundGradient && tag == 8;
        // Phoenix sends gradients as a stop list or an object containing a colors list.
        if (!topLevel && (prop == backgroundGradient || (gradientObject && prop == gradientColors))) {
            if (tag == 3) {
                Long to = current.gradient(OpWalker.readI32(bytes, at) & 0xffffffffL);
                if (to != null) {
                    batch.put32(at, to.intValue());
                    return;
                }
            } else if (tag == 4) {
                Long to = current.gradient(OpWalker.readI64(bytes, at));
                if (to != null) {
                    batch.put64(at, to);
                    return;
                }
            }
        }
        String role = prop >= 0 && prop < roleOf.length ? roleOf[prop] : null;
        switch (tag) {
            case 4: {
                long value = OpWalker.readI64(bytes, at);
                if ((value >>> 32) != 0 || (prop >= 0 && prop < notColour.length && notColour[prop])) return;
                Long to = current.map(role, value);
                if (to != null) batch.put64(at, "bg".equals(role) ? solid(current, to) : to);
                else diagnostics.unmapped(prop, value);
                return;
            }
            case 3: {
                if (role == null || !topLevel) return;
                long value = OpWalker.readI32(bytes, at) & 0xffffffffL;
                Long to = current.map(role, value);
                if (to != null) batch.put32(at, (int) (long) to);
                return;
            }
            case 11: {
                int count = OpWalker.readI32(bytes, at);
                for (int i = 0; i < count; i++) {
                    int position = at + 4 + 4 * i;
                    long value = OpWalker.readI32(bytes, position) & 0xffffffffL;
                    Long to = current.exact(role, value);
                    if (to != null) batch.put32(position, (int) (long) to);
                }
                return;
            }
            default:
        }
    }

    @Override
    public void valueEnd(Batch batch, int node, int prop, int tag, int at, int end, boolean portable) {
        if (tag != 12 || (prop != worklet && prop != viewMotion)) return;
        CompiledTheme current = theme;
        if (current.isEmpty()) return;

        // A word patch has a six-byte header, followed by index/value pairs.
        byte[] bytes = batch.bytes();
        for (int position = at + 8; position <= end - 4; position += 6) {
            long value = OpWalker.readI32(bytes, position) & 0xffffffffL;
            Long to = current.exact("bg", value);
            if (to != null) batch.put32(position, to.intValue());
        }
    }

    /** Phoenix 357200's motion frame starts with triples of node id, motion property and value. */
    public void motionFrame(int[] frame, boolean tick, HostViews views) {
        CompiledTheme current = theme;
        if (current.isEmpty() || frame.length == 0) return;
        // nativeTick prefixes a counted layout section. nativeFrameInto starts with the property count.
        if (tick && (frame[0] < 0 || frame[0] >= frame.length - 1)) return;
        int start = tick ? frame[0] + 1 : 0;
        int count = frame[start];
        if (count < 0 || count > (frame.length - start - 1) / 3) return;

        int thumbBorder = current.token("SWITCH_THUMB_BORDER_DEFAULT", 0);
        int radioIndicator = current.token("RADIO_INDICATOR_SELECTED", 0);
        for (int index = start + 1, end = start + 1 + count * 3; index < end; index += 3) {
            int property = frame[index + 1];
            String role;
            switch (property) {
                case 8: role = "bg"; break;
                case 10: role = "border"; break;
                case 11: // Image tint
                case 12: role = "fg"; break; // Text colour
                default: continue;
            }
            long from = frame[index + 2] & 0xffffffffL;
            Long to = current.map(role, from);
            if (to == null) continue;
            frame[index + 2] = to.intValue();

            boolean thumb = property == 8 && from == 0xffffffffL && to == 0xff000000L;
            boolean selectedRadio = property == 10 && from == selectedRadioColour;
            int controlColour = thumb ? thumbBorder : selectedRadio ? radioIndicator : 0;
            if (controlColour == 0 || views == null || Looper.myLooper() != Looper.getMainLooper()) continue;
            View control = views.get(frame[index]);
            if (control == null) continue;
            if (control.getWidth() > 0) styleControl(control, thumb, controlColour);
            else control.postOnAnimation(() -> {
                if (theme == current) styleControl(control, thumb, controlColour);
            });
        }
    }

    private static void styleControl(View control, boolean thumb, int colour) {
        if (thumb) outlineSwitchThumb(control, colour);
        else colourRadioIndicator(control, colour);
    }

    private static void outlineSwitchThumb(View thumb, int colour) {
        if (!(thumb.getParent() instanceof ViewGroup) || !(thumb.getBackground() instanceof GradientDrawable)) return;
        ViewGroup track = (ViewGroup) thumb.getParent();
        GradientDrawable shape = (GradientDrawable) thumb.getBackground();
        int width = thumb.getWidth(), height = thumb.getHeight();
        // The switch is a circular view inside a wider pill. A radio ring has a square parent.
        if (height > 0 && Math.abs(width - height) <= 1 && height < track.getHeight()
                && track.getWidth() > track.getHeight() * 1.5 && track.getChildCount() == 1
                && shape.getCornerRadius() >= height / 2f) {
            int stroke = Math.max(1, Math.round(thumb.getResources().getDisplayMetrics().density));
            shape.setStroke(stroke, colour);
        }
    }

    private static void colourRadioIndicator(View control, int colour) {
        if (!(control instanceof ViewGroup) || !isSquare(control)) return;
        ViewGroup ring = (ViewGroup) control;
        if (ring.getChildCount() != 1 || !(ring.getChildAt(0) instanceof ViewGroup)) return;
        ViewGroup container = (ViewGroup) ring.getChildAt(0);
        if (container.getChildCount() != 1) return;
        View dot = container.getChildAt(0);
        if (isSquare(dot) && dot.getHeight() * 2 < ring.getHeight()
                && dot.getBackground() instanceof GradientDrawable) {
            GradientDrawable shape = (GradientDrawable) dot.getBackground();
            if (shape.getCornerRadius() >= dot.getHeight() / 2f) shape.setColor(colour);
        }
    }

    private static boolean isSquare(View view) {
        return view.getHeight() > 0 && Math.abs(view.getWidth() - view.getHeight()) <= 1;
    }

    /**
     * A background the guest drew opaque stays opaque. Themes may give surfaces some transparency to show artwork
     * through them (Valenced draws them over its artwork), but Phoenix stacks sheets, menus and the chat box over other
     * content, which would show through. So a translucent theme colour is laid over the theme's base colour.
     */
    private static long solid(CompiledTheme theme, long colour) {
        long alpha = (colour >>> 24) & 0xff;
        if (alpha == 0xff) return colour;
        long floor = theme.token("BACKGROUND_BASE_LOWEST", 0xff000000) & 0xffffffffL;
        long out = 0xffL << 24;
        for (int shift = 0; shift <= 16; shift += 8) {
            long over = (colour >> shift) & 0xff, under = (floor >> shift) & 0xff;
            out |= ((over * alpha + under * (255 - alpha) + 127) / 255) << shift;
        }
        return out;
    }

    /** A colour from a source that is not a prop (chat rows), by role name. */
    public Long mapRole(String role, long argb) {
        CompiledTheme current = theme;
        return current.isEmpty() ? null : current.map(role, argb);
    }
}
