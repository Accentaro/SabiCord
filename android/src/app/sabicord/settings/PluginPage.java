package app.sabicord.settings;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.Gravity;
import android.view.DragEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/**
 * Draws a plugin's settings page, the JSON tree {@code PluginRuntime.settings} returns, in Sabicord's look. The page
 * is plain data: handlers are numbers the plugin registered, called back through {@link Handler} with the new value as
 * JSON. The page is drawn again from a fresh tree after each handler ran, so a plugin only ever describes its state.
 */
final class PluginPage {
    interface Handler {
        void call(int callback, String json);
    }

    private final Ui ui;
    private final Handler handler;

    PluginPage(Ui ui, Handler handler) {
        this.ui = ui;
        this.handler = handler;
    }

    /** Adds the page's content to {@code into}, a vertical layout. */
    void render(LinearLayout into, JSONObject page) {
        JSONArray children = page.optJSONArray("children");
        for (int i = 0; children != null && i < children.length(); i++) {
            View view = block(children.optJSONObject(i));
            if (view != null) into.addView(view, ui.fill(into.getChildCount() == 0 ? 0 : 16));
        }
    }

    private View block(JSONObject node) {
        if (node == null) return null;
        switch (node.optString("$")) {
            case "Text": return text(node);
            case "TableRowGroup": return group(node);
            case "TableRadioGroup": return radioGroup(node);
            case "View": case "Stack": return container(node);
            case "Avatar": case "Image": return image(node);
            default: return row(node, null);
        }
    }

    private View container(JSONObject node) {
        JSONObject props = node.optJSONObject("props");
        LinearLayout layout = new LinearLayout(ui.activity);
        boolean row = "row".equals(props.optString("direction"));
        layout.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        int gap = ui.dp((float) props.optDouble("gap", 0));
        JSONArray children = node.optJSONArray("children");
        for (int i = 0; children != null && i < children.length(); i++) {
            View child = block(children.optJSONObject(i));
            if (child == null) continue;
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    row ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (layout.getChildCount() != 0) {
                if (row) params.leftMargin = gap;
                else params.topMargin = gap;
            }
            layout.addView(child, params);
        }
        return layout;
    }

    private View image(JSONObject node) {
        JSONObject props = node.optJSONObject("props");
        String uri = props.optString("uri");
        int width = props.optInt("width", 40), height = props.optInt("height", width);
        ImageView view = icon(uri, ui.strong);
        if (view == null) {
            view = new ImageView(ui.activity);
            Bitmap image = BitmapFactory.decodeFile(uri);
            if (image != null) view.setImageBitmap(image);
        }
        view.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(width), ui.dp(height)));
        float radius = (float) props.optDouble("radius", "Avatar".equals(node.optString("$")) ? width / 2f : 0);
        if (radius > 0) {
            view.setBackground(ui.rounded(0, radius));
            view.setClipToOutline(true);
        }
        return view;
    }

    private View text(JSONObject node) {
        JSONObject props = node.optJSONObject("props");
        String variant = props.optString("variant", "text-sm/normal");
        int size = variant.startsWith("text-md") ? 16 : variant.startsWith("text-xs") ? 12 : 13;
        TextView view = ui.text(content(node), size, variant.endsWith("semibold") ? ui.bold : ui.regular, colour(props.optString("color")));
        if ("center".equals(props.optString("align"))) view.setGravity(Gravity.CENTER_HORIZONTAL);
        view.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        return view;
    }

    private int colour(String token) {
        switch (token) {
            case "text-muted": return ui.muted;
            case "text-brand": return ui.brand;
            case "text-feedback-critical": return ui.critical;
            default: return ui.text;
        }
    }

    private static String content(JSONObject node) {
        StringBuilder out = new StringBuilder();
        JSONArray children = node.optJSONArray("children");
        for (int i = 0; children != null && i < children.length(); i++) out.append(children.opt(i));
        return out.toString();
    }

    // ---- groups and rows ------------------------------------------------------------------------------------------

    private View group(JSONObject node) {
        return titled(node.optJSONObject("props"), rows(node, null));
    }

    private View radioGroup(JSONObject node) {
        return titled(node.optJSONObject("props"), rows(node, node.optJSONObject("props")));
    }

    /** A group's heading and description above its card. */
    private View titled(JSONObject props, LinearLayout card) {
        LinearLayout group = new LinearLayout(ui.activity);
        group.setOrientation(LinearLayout.VERTICAL);
        String title = props.optString("title", "");
        if (!title.isEmpty()) {
            TextView heading = ui.text(title, 13, ui.bold, ui.muted);
            heading.setPadding(ui.dp(4), 0, 0, ui.dp(6));
            group.addView(heading);
        }
        String description = props.optString("description", "");
        if (!description.isEmpty()) {
            TextView note = ui.text(description, 12, ui.regular, ui.muted);
            note.setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(6));
            group.addView(note);
        }
        group.addView(card);
        return group;
    }

    /** The card of a group; {@code radio} is the group's own props when it is a radio group. */
    private LinearLayout rows(JSONObject node, JSONObject radio) {
        LinearLayout card = new LinearLayout(ui.activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ui.rounded(ui.card, 14));
        card.setClipToOutline(true);
        JSONArray children = node.optJSONArray("children");
        for (int i = 0; children != null && i < children.length(); i++) {
            JSONObject child = children.optJSONObject(i);
            View row = child == null ? null : row(child, radio);
            if (row == null) continue;
            if (card.getChildCount() > 0) {
                View divider = new View(ui.activity);
                divider.setBackgroundColor(ui.border);
                card.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
            card.addView(row);
        }
        return card;
    }

    View row(JSONObject node, JSONObject radio) {
        JSONObject props = node.optJSONObject("props");
        switch (node.optString("$")) {
            case "TableReorderRow": return reorderRow(props);
            case "TableRow": return tableRow(props);
            case "TableTextRow": return textRow(props);
            case "TextInput": return textInput(props, EditorInfo.IME_ACTION_DONE);
            case "SearchInput": return textInput(props, EditorInfo.IME_ACTION_SEARCH);
            case "Checkbox": return choiceControl(props, new CheckBox(ui.activity));
            case "Radio": return choiceControl(props, new RadioButton(ui.activity));
            case "PopupMenu": return popupMenu(node, props);
            case "TableSwitchRow": return switchRow(props);
            case "TableRadioRow": return radio == null ? null : radioRow(props, radio);
            case "TableSliderRow": return sliderRow(props);
            default: return null;
        }
    }

    private View textInput(JSONObject props, int actionId) {
        EditText input = new EditText(ui.activity);
        input.setSingleLine(true);
        input.setContentDescription(props.optString("label"));
        input.setHint(props.optString("placeholder", props.optString("label")));
        input.setTextColor(ui.text);
        input.setHintTextColor(ui.muted);
        input.setTypeface(ui.regular);
        input.setTextSize(16);
        input.setBackground(ui.outlined(ui.card, ui.border | 0xff000000, 10));
        input.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        if (props.has("maxLength")) input.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(Math.max(0, props.optInt("maxLength")))
        });
        input.setText(props.optString("value"));
        input.setImeOptions(actionId);
        JSONObject submit = props.optJSONObject("onSubmit");
        if (submit == null) return input;
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != actionId && (event == null || event.getKeyCode() != KeyEvent.KEYCODE_ENTER)) return false;
            if (event != null && event.getAction() != KeyEvent.ACTION_UP) return true;
            handler.call(submit.optInt("$cb"), json(view.getText().toString()));
            return false;
        });
        return input;
    }

    private View choiceControl(JSONObject props, CompoundButton button) {
        button.setText(props.optString("label"));
        button.setTextColor(ui.text);
        button.setTypeface(ui.regular);
        button.setTextSize(16);
        button.setButtonTintList(new android.content.res.ColorStateList(
                new int[][] {{android.R.attr.state_checked}, {}}, new int[] {ui.brand, ui.muted}));
        button.setChecked(props.optBoolean("checked"));
        button.setEnabled(!props.optBoolean("disabled"));
        int callback = props.optJSONObject("onValueChange").optInt("$cb");
        button.setOnCheckedChangeListener((view, checked) -> handler.call(callback, String.valueOf(checked)));
        return button;
    }

    /** The row's frame: icon, label and sub-label; the caller adds what goes at the right. */
    private LinearLayout frame(JSONObject props, int labelColour) {
        LinearLayout row = new LinearLayout(ui.activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(14), ui.dp(12));
        ImageView icon = icon(props.optString("icon", ""), labelColour);
        if (icon != null) {
            ((LinearLayout.LayoutParams) icon.getLayoutParams()).rightMargin = ui.dp(14);
            row.addView(icon);
        }
        LinearLayout texts = new LinearLayout(ui.activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(ui.text(props.optString("label"), 16, ui.medium, labelColour));
        String sub = props.optString("subLabel", "");
        if (!sub.isEmpty()) texts.addView(ui.text(sub, 13, ui.regular, ui.muted));
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textParams.rightMargin = ui.dp(8);
        row.addView(texts, textParams);
        return row;
    }

    private ImageView icon(String uri, int tint) {
        if (!uri.startsWith("res://")) return null;
        return ui.icon(uri.substring("res://".length()), tint, 24);
    }

    private View reorderRow(JSONObject props) {
        boolean visible = props.optBoolean("visible", true);
        String label = props.optString("label");
        LinearLayout row = frame(props, visible ? ui.strong : ui.muted);
        View eye = editorButton(visible ? "eye" : "eye_slash", visible ? "?" : "?",
                (visible ? "Hide " : "Show ") + label);
        row.addView(eye);
        ui.pressable(eye, () -> handler.call(props.optJSONObject("onToggle").optInt("$cb"), null));
        JSONObject drop = props.optJSONObject("onDrop");
        if (drop == null) return row;
        String key = props.optString("itemId");
        View grip = editorButton("drag", "?", "Drag " + label);
        row.addView(grip);
        grip.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                return view.startDragAndDrop(null, new View.DragShadowBuilder(row), key, 0);
            }
            return true;
        });
        row.setOnDragListener((view, event) -> {
            Object source = event.getLocalState();
            if (!(source instanceof String) || key.equals(source)) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED: view.setAlpha(0.65f); break;
                case DragEvent.ACTION_DRAG_EXITED:
                case DragEvent.ACTION_DRAG_ENDED: view.setAlpha(1f); break;
                case DragEvent.ACTION_DROP:
                    view.setAlpha(1f);
                    JSONArray position = new JSONArray().put(source).put(event.getY() >= view.getHeight() / 2f);
                    handler.call(drop.optInt("$cb"), position.toString());
                    break;
                default: break;
            }
            return true;
        });
        return row;
    }

    private View editorButton(String iconName, String fallback, String label) {
        ImageView icon = ui.icon("ic_mana_" + iconName, ui.strong, 22);
        View button;
        if (icon != null) {
            icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            icon.setPadding(ui.dp(11), ui.dp(11), ui.dp(11), ui.dp(11));
            button = icon;
        } else {
            TextView text = ui.text(fallback, 22, ui.medium, ui.strong);
            text.setGravity(Gravity.CENTER);
            button = text;
        }
        button.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        button.setContentDescription(label);
        return button;
    }

    private View popupMenu(JSONObject node, JSONObject props) {
        View trigger = frame(props, ui.strong);
        ui.pressable(trigger, () -> {
            android.widget.PopupMenu popup = new android.widget.PopupMenu(ui.activity, trigger);
            JSONArray items = node.optJSONArray("children");
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null || !"MenuItem".equals(item.optString("$"))) continue;
                JSONObject value = item.optJSONObject("props");
                JSONObject action = value.optJSONObject("onPress");
                if (action == null) continue;
                popup.getMenu().add(value.optString("label"))
                        .setEnabled(!value.optBoolean("disabled"))
                        .setOnMenuItemClickListener(ignored -> {
                            handler.call(action.optInt("$cb"), null);
                            return true;
                        });
            }
            popup.show();
        });
        return trigger;
    }

    private View tableRow(JSONObject props) {
        boolean danger = "danger".equals(props.optString("variant"));
        LinearLayout row = frame(props, danger ? ui.critical : ui.strong);
        JSONObject trailing = props.optJSONObject("trailing");
        if (trailing != null) row.addView(trailingView(trailing));
        JSONObject press = props.optJSONObject("onPress");
        if (press != null) ui.pressable(row, () -> handler.call(press.optInt("$cb"), null));
        return row;
    }

    private View textRow(JSONObject props) {
        LinearLayout row = frame(props, ui.strong);
        JSONObject callback = props.optJSONObject("onValueChange");
        if (callback == null) return row;
        ui.pressable(row, () -> {
            android.widget.EditText input = new android.widget.EditText(ui.activity);
            input.setSingleLine(true);
            input.setFilters(new android.text.InputFilter[] {
                    new android.text.InputFilter.LengthFilter(Math.max(0, props.optInt("maxLength")))
            });
            input.setText(props.optString("value"));
            input.setSelection(input.length());
            new android.app.AlertDialog.Builder(ui.activity)
                    .setTitle(props.optString("label")).setView(input)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, (dialog, which) ->
                            handler.call(callback.optInt("$cb"), json(input.getText().toString())))
                    .show();
        });
        return row;
    }

    private View switchRow(JSONObject props) {
        LinearLayout row = frame(props, ui.strong);
        android.widget.Switch toggle = ui.toggle(props.optBoolean("value"));
        int callback = props.optJSONObject("onValueChange").optInt("$cb");
        toggle.setOnCheckedChangeListener((view, on) -> handler.call(callback, String.valueOf(on)));
        row.addView(toggle);
        return row;
    }

    private View radioRow(JSONObject props, JSONObject group) {
        LinearLayout row = frame(props, ui.strong);
        Object value = props.opt("value");
        row.addView(ui.ring(String.valueOf(value).equals(String.valueOf(group.opt("value"))), true));
        int callback = group.optJSONObject("onChange").optInt("$cb");
        ui.pressable(row, () -> handler.call(callback, json(value)));
        return row;
    }

    private View sliderRow(JSONObject props) {
        double min = props.optDouble("min", 0), max = props.optDouble("max", 1), step = props.optDouble("step", 0.01);
        boolean percent = !"number".equals(props.optString("display", "percent"));
        String unit = props.optString("unit", "");
        int steps = Math.max(1, (int) Math.round((max - min) / step));
        int callback = props.optJSONObject("onValueChange").optInt("$cb");

        // The label and its readout share the first line, the bar sits under it.
        LinearLayout line = frame(props, ui.strong);
        line.setPadding(0, 0, 0, 0);
        TextView readout = ui.text("", 14, ui.medium, ui.muted);
        line.addView(readout);
        LinearLayout row = new LinearLayout(ui.activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(14), ui.dp(8));
        row.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        SeekBar bar = ui.slider(steps, (int) Math.round((props.optDouble("value", min) - min) / step));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(ui.border | 0xff000000));
        readout.setText(display(min + bar.getProgress() * step, percent, unit));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                readout.setText(display(min + progress * step, percent, unit));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                handler.call(callback, String.valueOf(Math.round((min + seekBar.getProgress() * step) * 1e6) / 1e6));
            }
        });
        row.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** A value as JSON text, which is how handlers receive it. */
    private static String json(Object value) {
        String wrapped = new JSONArray().put(value).toString();
        return wrapped.substring(1, wrapped.length() - 1);
    }

    private static String display(double value, boolean percent, String unit) {
        if (percent) return Math.round(value * 100) + "%";
        return (value == Math.rint(value) ? String.valueOf((long) value) : String.format(Locale.ROOT, "%.2f", value)) + unit;
    }

    // ---- what rows show at the right ------------------------------------------------------------------------------

    private View trailingView(JSONObject node) {
        JSONObject props = node.optJSONObject("props");
        float alpha = props.optBoolean("dimmed") ? 0.4f : 1f;
        View view;
        LinearLayout.LayoutParams params;
        if ("Thumbnail".equals(node.optString("$"))) {
            ImageView image = new ImageView(ui.activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap bitmap = thumbnail(props.optString("uri"));
            if (bitmap != null) image.setImageBitmap(bitmap);
            image.setBackground(ui.rounded(ui.border, 4));
            image.setClipToOutline(true);
            view = image;
            params = new LinearLayout.LayoutParams(ui.dp(64), ui.dp(24));
        } else {
            view = new View(ui.activity);
            view.setBackground(ui.outlined(props.optInt("colour") | 0xff000000, ui.border, 6));
            params = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
        }
        view.setAlpha(alpha);
        view.setLayoutParams(params);
        return view;
    }

    /** A small copy of a saved image; plugins' images live in files of our own, so this is a quick local read. */
    private static Bitmap thumbnail(String path) {
        if (!new File(path).isFile()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = Math.max(1, bounds.outWidth / 256);
        return BitmapFactory.decodeFile(path, options);
    }
}
