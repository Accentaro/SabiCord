package app.sabicord.settings;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.sabicord.motion.Motion;

import app.sabicord.theme.CompiledTheme;

/**
 * Builds our pages' views in Phoenix's look: the active theme's token colours, Discord's own ggsans fonts and
 * Discord's {@code ic_mana_*} icons.
 */
final class Ui {
    final Activity activity;
    final int page, card, text, strong, muted, brand, onBrand, border, critical;
    private final CompiledTheme theme;
    final Typeface regular, medium, bold;
    private java.util.Map<String, String> aliases;

    Ui(Activity activity, CompiledTheme theme) {
        this.activity = activity;
        this.theme = theme;
        page = opaque(theme.token("BACKGROUND_BASE_LOWER", 0xff323339));
        card = opaque(theme.token("BACKGROUND_SURFACE_HIGH", 0xff3b3c43));
        text = theme.token("TEXT_DEFAULT", 0xffdbdee1);
        strong = theme.token("TEXT_STRONG", 0xffffffff);
        muted = theme.token("TEXT_MUTED", 0xff94959c);
        brand = opaque(theme.token("BACKGROUND_BRAND", 0xff5865f2));
        onBrand = theme.token("WHITE", 0xffffffff);
        border = theme.token("BORDER_SUBTLE", 0x1f97979f);
        critical = theme.token("TEXT_FEEDBACK_CRITICAL", 0xfff57976);
        regular = font("ggsans-Normal");
        medium = font("ggsans-Medium");
        bold = font("ggsans-Semibold");
    }

    int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, activity.getResources().getDisplayMetrics()));
    }

    TextView text(String value, int sp, Typeface face, int colour) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(colour);
        if (face != null) view.setTypeface(face);
        return view;
    }

    GradientDrawable rounded(int fill, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    GradientDrawable outlined(int fill, int stroke, float radius) {
        GradientDrawable shape = rounded(fill, radius);
        shape.setStroke(dp(1.5f), stroke);
        return shape;
    }

    /** Ripple feedback and a click action. */
    void pressable(View view, Runnable action) {
        view.setForeground(ripple((strong & 0xffffff) | 0x22000000));
        view.setOnClickListener(v -> action.run());
    }

    static RippleDrawable ripple(int colour) {
        return new RippleDrawable(ColorStateList.valueOf(colour), null, new ColorDrawable(Color.WHITE));
    }

    /** A Phoenix icon by name (`ic_mana_star`), tinted; null when this build lacks it. */
    ImageView icon(String name, int tint, int size) {
        int id = drawable(name);
        if (id == 0) return null;
        ImageView view = new ImageView(activity);
        view.setImageResource(id);
        view.setImageTintList(ColorStateList.valueOf(tint));
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return view;
    }

    /** Most icons are drawables of that name; the rest are named in Phoenix's alias file, which points at the real one. */
    private int drawable(String name) {
        int id = activity.getResources().getIdentifier(name, "drawable", activity.getPackageName());
        if (id != 0) return id;
        if (aliases == null) {
            java.util.Map<String, String> loaded = new java.util.HashMap<>();
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    activity.getAssets().open("phoenix_fat_client_aliases.txt"), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    String[] fields = line.trim().split(" ");
                    if (fields.length == 3 && fields[0].equals("drawable")) loaded.put(fields[1], fields[2]);
                }
            } catch (java.io.IOException unavailable) {
                // Without the file only directly named drawables resolve.
            }
            aliases = loaded;
        }
        String real = aliases.get(name);
        return real == null ? 0 : activity.getResources().getIdentifier(real, "drawable", activity.getPackageName());
    }

    /** A switch in Phoenix's colours. Set the listener after the state, so setting it does not report a change. */
    android.widget.Switch toggle(boolean on) {
        android.widget.Switch toggle = new android.widget.Switch(activity);
        toggle.setChecked(on);
        int thumbBorder = theme.token("SWITCH_THUMB_BORDER_DEFAULT", 0);
        if (thumbBorder != 0) {
            int stroke = dp(1.5f);
            ShapeDrawable thumb = new ShapeDrawable(new OvalShape() {
                private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override public void draw(Canvas canvas, Paint fill) {
                    float x = getWidth() / 2f, y = getHeight() / 2f;
                    float radius = Math.min(x, y);
                    canvas.drawCircle(x, y, radius, fill);
                    edge.setColor(thumbBorder);
                    edge.setStyle(Paint.Style.STROKE);
                    edge.setStrokeWidth(stroke);
                    canvas.drawCircle(x, y, radius - stroke / 2f, edge);
                }
            });
            thumb.getPaint().setColor(theme.token("SWITCH_THUMB_BACKGROUND_DEFAULT", page));
            thumb.setIntrinsicWidth(dp(20));
            thumb.setIntrinsicHeight(dp(20));
            GradientDrawable selected = rounded(theme.token("SWITCH_BACKGROUND_SELECTED_DEFAULT", page), 14);
            selected.setStroke(dp(1), theme.token("SWITCH_BORDER_SELECTED_DEFAULT", strong));
            GradientDrawable unselected = rounded(theme.token("SWITCH_BACKGROUND_DEFAULT", page), 14);
            unselected.setStroke(dp(1), theme.token("SWITCH_BORDER_DEFAULT", border));
            for (GradientDrawable shape : new GradientDrawable[] {selected, unselected}) {
                shape.setSize(dp(56), dp(28));
            }
            StateListDrawable track = new StateListDrawable() {
                @Override public boolean getPadding(android.graphics.Rect padding) {
                    padding.set(dp(4), 0, dp(4), 0);
                    return true;
                }
            };
            track.addState(new int[] {android.R.attr.state_checked}, selected);
            track.addState(new int[0], unselected);
            toggle.setThumbDrawable(thumb);
            toggle.setTrackDrawable(track);
            toggle.setSwitchMinWidth(dp(56));
            toggle.setSplitTrack(false);
            return toggle;
        }
        toggle.setThumbTintList(new ColorStateList(new int[][] {{android.R.attr.state_checked}, {}}, new int[] {onBrand, muted}));
        toggle.setTrackTintList(new ColorStateList(new int[][] {{android.R.attr.state_checked}, {}}, new int[] {brand, border | 0xff000000}));
        return toggle;
    }

    /** A radio ring: an outline, filled with a dot when selected. */
    View ring(boolean selected, boolean enabled) {
        int indicator = theme.token("RADIO_INDICATOR_SELECTED", 0);
        int chosen = indicator == 0 ? brand : theme.token("RADIO_BORDER_SELECTED", indicator);
        int normal = indicator == 0 ? muted : theme.token("RADIO_BORDER_DEFAULT", muted);
        int colour = !enabled ? normal & 0x80ffffff : selected ? chosen : normal;
        int strokeWidth = indicator == 0 ? dp(2) : dp(1.5f);
        View ring = new View(activity) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas canvas) {
                float centre = getWidth() / 2f;
                paint.setColor(colour);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(strokeWidth);
                canvas.drawCircle(centre, centre, centre - strokeWidth, paint);
                if (!selected) return;
                paint.setColor(indicator == 0 ? colour : indicator);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(centre, centre, dp(indicator == 0 ? 6 : 4), paint);
            }
        };
        ring.setLayoutParams(new LinearLayout.LayoutParams(dp(24), dp(24)));
        return ring;
    }

    /** A row of colour dots previewing a theme. */
    LinearLayout swatches(int[] colours) {
        LinearLayout row = new LinearLayout(activity);
        for (int colour : colours) {
            View dot = new View(activity);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(colour);
            circle.setStroke(dp(1), border);
            dot.setBackground(circle);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(16), dp(16));
            params.rightMargin = dp(5);
            row.addView(dot, params);
        }
        return row;
    }

    LinearLayout.LayoutParams fill(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        return params;
    }

    /** A bottom sheet that closes on a downward drag, Back or a tap outside. */
    Dialog sheet(String title, View content) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(10), dp(16), dp(24));
        GradientDrawable background = new GradientDrawable();
        background.setColor(page);
        float radius = dp(20);
        background.setCornerRadii(new float[] {radius, radius, radius, radius, 0, 0, 0, 0});
        body.setBackground(background);
        View handle = new View(activity);
        handle.setBackground(rounded(muted & 0x66ffffff, 3));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(36), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(14);
        body.addView(handle, handleParams);
        if (title != null) {
            TextView heading = text(title, 18, bold, strong);
            heading.setPadding(dp(4), 0, 0, dp(12));
            body.addView(heading);
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        body.addView(scroll);
        Dialog sheet = new Dialog(activity, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar) {
            private final int[] contentPosition = new int[2];
            private final Motion.Axis axis = new Motion.Axis(body::setTranslationY);
            private Motion.Drag drag;
            private float start;

            @Override
            public boolean dispatchTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    clearDrag();
                    scroll.getLocationOnScreen(contentPosition);
                    if (event.getRawY() < contentPosition[1] || !scroll.canScrollVertically(-1))
                        drag = new Motion.Drag(body, event);
                } else if (drag != null) {
                    boolean consumed = drag.claimed();
                    if (!drag.valid(event) || action == MotionEvent.ACTION_CANCEL) {
                        clearDrag();
                        if (consumed) axis.settle(0, 0, body.getHeight(), () -> {});
                        return consumed || super.dispatchTouchEvent(event);
                    }
                    float delta = drag.update(event);
                    if (!consumed && action == MotionEvent.ACTION_MOVE) {
                        int classified = drag.classify(event, delta, axis.position() > 0 ? 0 : 1);
                        if (classified < 0) clearDrag();
                        if (classified > 0) {
                            consumed = true;
                            axis.interrupt();
                            start = axis.position();
                            MotionEvent cancel = MotionEvent.obtain(event);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            super.dispatchTouchEvent(cancel);
                            cancel.recycle();
                        }
                    }
                    if (consumed) axis.move(Motion.clamp(start + delta, body.getHeight()));
                    if (action == MotionEvent.ACTION_UP) {
                        float velocity = drag.velocity();
                        clearDrag();
                        if (consumed) {
                            float range = body.getHeight();
                            boolean dismiss = Motion.openAfterRelease(axis.position(), range, velocity);
                            axis.settle(dismiss ? range : 0, velocity, range, () -> {
                                if (dismiss) cancel();
                            });
                        }
                    }
                    if (consumed) return true;
                }
                return super.dispatchTouchEvent(event);
            }

            @Override protected void onStop() {
                clearDrag();
                axis.interrupt();
                axis.move(0);
                super.onStop();
            }

            private void clearDrag() {
                if (drag != null) drag.recycle();
                drag = null;
            }
        };
        sheet.setContentView(body);
        sheet.setCanceledOnTouchOutside(true);
        Window window = sheet.getWindow();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.setBackgroundDrawable(null);
            window.setWindowAnimations(android.R.style.Animation_InputMethod);
            window.setDimAmount(0.5f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        return sheet;
    }

    /** A sheet row: icon, title, subtitle. */
    View sheetRow(LinearLayout parent, String icon, String title, String subtitle, int titleColour, Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setBackground(rounded(card, 12));
        row.setClipToOutline(true);
        ImageView image = icon == null ? null : icon(icon, titleColour, 24);
        if (image != null) {
            ((LinearLayout.LayoutParams) image.getLayoutParams()).rightMargin = dp(14);
            row.addView(image);
        }
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 16, medium, titleColour));
        if (subtitle != null) texts.addView(text(subtitle, 13, regular, muted));
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (action != null) pressable(row, action);
        parent.addView(row, fill(parent.getChildCount() == 0 ? 0 : 8));
        return row;
    }

    private Typeface font(String name) {
        try {
            return Typeface.createFromAsset(activity.getAssets(), "fonts/" + name + ".ttf");
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int opaque(int colour) { return colour | 0xff000000; }
}
