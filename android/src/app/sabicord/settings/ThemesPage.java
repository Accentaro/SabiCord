package app.sabicord.settings;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import app.sabicord.Diagnostics;
import app.sabicord.themes.Files;
import app.sabicord.themes.ThemePackage;
import app.sabicord.themes.Themes;

/**
 * The pages behind the Sabicord section's rows. Customization lists Colors, Fonts and Icons, which share one layout:
 * a card per option with a ring selector, Discord's own option first, then each group's options under its name. The
 * gear at the top right opens a sheet to import themes and manage installed ones. Plugins is a placeholder until the
 * plugin runtime exists.
 *
 * Pages are full-screen dialogs on Discord's activity, so the guest's navigator is never touched; Back closes them.
 */
public final class ThemesPage {
    private enum Page {
        CUSTOMIZATION("Customization", null), COLORS("Colors", "ic_mana_paintbrush_thick"), FONTS("Fonts", "ic_mana_a"),
        ICONS("Icons", "ic_mana_sticker_small"), PLUGINS("Plugins", null);

        final String title;
        final String icon;

        Page(String title, String icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    private final Themes themes;
    private final Diagnostics diagnostics;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Activity activity;
    private Ui ui;
    private Dialog dialog;
    private LinearLayout content;
    private Page page = Page.CUSTOMIZATION;
    private boolean changed;
    private String message;
    private boolean messageIsError;
    /** Android 13+ back callback, registered while a Customization sub-page shows. */
    private Object backCallback;

    public ThemesPage(Themes themes, Diagnostics diagnostics) {
        this.themes = themes;
        this.diagnostics = diagnostics;
    }

    /** Opens a row's page from a view inside Discord's activity. */
    public void open(SettingsEntry.Row row, View from) {
        Activity host = activityOf(from.getContext());
        if (host == null || (dialog != null && dialog.isShowing())) return;
        activity = host;
        page = row == SettingsEntry.Row.PLUGINS ? Page.PLUGINS : Page.CUSTOMIZATION;
        message = null;
        backCallback = null;
        dialog = new Dialog(host, android.R.style.Theme_DeviceDefault_NoActionBar);
        ScrollView scroll = new ScrollView(host);
        content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        FrameLayout root = new FrameLayout(host);
        root.setFitsSystemWindows(true);
        root.addView(scroll);
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        // Back on a Customization sub-page returns to the list instead of closing. Discord opts into Android 13's
        // back callbacks, which bypass key events, so both paths are handled (see updateBack).
        dialog.setOnKeyListener((d, key, event) -> {
            if (key != android.view.KeyEvent.KEYCODE_BACK || event.getAction() != android.view.KeyEvent.ACTION_UP) {
                return key == android.view.KeyEvent.KEYCODE_BACK && isSubPage();
            }
            if (!isSubPage()) return false;
            go(Page.CUSTOMIZATION);
            return true;
        });
        render();
        dialog.show();
    }

    private boolean isSubPage() { return page == Page.COLORS || page == Page.FONTS || page == Page.ICONS; }

    private void go(Page next) {
        page = next;
        message = null;
        render();
        ((ScrollView) content.getParent()).scrollTo(0, 0);
    }

    // ---- pages ----------------------------------------------------------------------------------------------------

    private void render() {
        ui = new Ui(activity, themes.active());
        View root = (View) content.getParent().getParent();
        root.setBackgroundColor(ui.page);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setStatusBarColor(ui.page);
            window.setNavigationBarColor(ui.page);
        }
        content.removeAllViews();
        content.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(32));
        header();
        if (changed && (page == Page.COLORS || page == Page.CUSTOMIZATION)) restartBanner();
        if (message != null) notice(message, messageIsError);

        List<String> errors = new ArrayList<>();
        List<ThemePackage> packages = themes.repository().list(errors);
        switch (page) {
            case CUSTOMIZATION: customization(); break;
            case COLORS: colors(packages); break;
            case FONTS: packs(packages, false); break;
            case ICONS: packs(packages, true); break;
            default: hint("Plugins are coming soon. Sabicord's plugin API is being designed; this is where you will "
                    + "install, turn on and configure them.");
        }
        for (String error : errors) hint("Could not read " + error);
        updateBack();
    }

    private void updateBack() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        android.window.OnBackInvokedDispatcher dispatcher = dialog.getOnBackInvokedDispatcher();
        if (isSubPage() && backCallback == null) {
            android.window.OnBackInvokedCallback callback = () -> go(Page.CUSTOMIZATION);
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            backCallback = callback;
        } else if (!isSubPage() && backCallback != null) {
            dispatcher.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) backCallback);
            backCallback = null;
        }
    }

    /** Colors, Fonts and Icons as one card of rows, like Discord's own settings groups. */
    private void customization() {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ui.rounded(ui.card, 14));
        card.setClipToOutline(true);
        String[] values = {themes.activeName(), "Discord", "Discord"};
        Page[] pages = {Page.COLORS, Page.FONTS, Page.ICONS};
        for (int i = 0; i < pages.length; i++) {
            if (i > 0) {
                View divider = new View(activity);
                divider.setBackgroundColor(ui.border);
                LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                line.leftMargin = ui.dp(56);
                card.addView(divider, line);
            }
            Page target = pages[i];
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(16), 0, ui.dp(12), 0);
            row.setMinimumHeight(ui.dp(56));
            ImageView icon = ui.icon(target.icon, ui.strong, 24);
            if (icon != null) {
                ((LinearLayout.LayoutParams) icon.getLayoutParams()).rightMargin = ui.dp(16);
                row.addView(icon);
            }
            row.addView(ui.text(target.title, 16, ui.medium, ui.strong),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(ui.text(values[i], 14, ui.regular, ui.muted));
            TextView chevron = ui.text("›", 22, ui.medium, ui.muted);
            chevron.setPadding(ui.dp(10), 0, ui.dp(4), ui.dp(2));
            row.addView(chevron);
            row.setContentDescription(target.title);
            ui.pressable(row, () -> go(target));
            card.addView(row);
        }
        content.addView(card, ui.fill(4));
        hint("Themes change Discord's colors and background. Font and icon packs come with themes; applying them is "
                + "coming soon.");
    }

    private void colors(List<ThemePackage> packages) {
        Themes.Selection picked = themes.colors();
        option("Discord", "Default Discord colors.", themes.swatches(null, null, null), picked == null, true,
                () -> select(null, null, null));
        int count = 0;
        for (ThemePackage pack : packages) {
            for (ThemePackage.Group group : pack.groups.values()) {
                if (group.themes.isEmpty()) continue;
                heading(group.name);
                for (ThemePackage.Entry theme : group.themes.values()) {
                    count++;
                    boolean selected = picked != null && picked.is(pack.id, group.id, theme.id);
                    option(theme.name, theme.description, themes.swatches(pack.id, group.id, theme.id), selected, true,
                            () -> select(pack.id, group.id, theme.id));
                }
            }
        }
        if (count == 0) hint("Install a theme to get color themes. Tap the gear to import one.");
    }

    /** Fonts or icons: listed from installed packages, not applied yet. */
    private void packs(List<ThemePackage> packages, boolean icons) {
        String kind = icons ? "icon" : "font";
        option("Discord", icons ? "Default Discord icons." : "gg sans, Discord's own font.", null, true, true, () -> { });
        int count = 0;
        for (ThemePackage pack : packages) {
            for (ThemePackage.Group group : pack.groups.values()) {
                java.util.Map<String, ThemePackage.Entry> entries = icons ? group.iconPacks : group.fontPacks;
                if (entries.isEmpty()) continue;
                heading(group.name);
                for (ThemePackage.Entry entry : entries.values()) {
                    count++;
                    option(entry.name, entry.description, null, false, false, null);
                }
            }
        }
        hint(count == 0
                ? "Install a theme that comes with " + kind + " packs to see them here. Tap the gear to import one."
                : "Applying " + kind + " packs is coming soon. Packs from your installed themes are listed above.");
    }

    // ---- building blocks ------------------------------------------------------------------------------------------

    private void header() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, ui.dp(10), 0, ui.dp(14));
        TextView back = ui.text("←", 22, ui.medium, ui.brand);
        back.setPadding(ui.dp(2), ui.dp(2), ui.dp(14), ui.dp(2));
        back.setContentDescription("Back");
        ui.pressable(back, () -> {
            if (isSubPage()) go(Page.CUSTOMIZATION);
            else dialog.dismiss();
        });
        bar.addView(back);
        bar.addView(ui.text(page.title, 18, ui.bold, ui.strong),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (isSubPage()) {
            FrameLayout gear = new FrameLayout(activity);
            gear.setBackground(ui.outlined(0, ui.brand, 8));
            gear.setClipToOutline(true);
            gear.setContentDescription("Add or manage themes");
            ImageView icon = ui.icon("ic_mana_settings_circle", ui.brand, 20);
            if (icon != null) {
                FrameLayout.LayoutParams centred = new FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER);
                gear.addView(icon, centred);
            } else {
                TextView glyph = ui.text("⚙", 18, ui.medium, ui.brand);
                gear.addView(glyph, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            }
            ui.pressable(gear, this::addSheet);
            bar.addView(gear, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        }
        content.addView(bar);
    }

    private void heading(String title) {
        TextView label = ui.text(title, 14, ui.medium, ui.text);
        label.setPadding(ui.dp(4), 0, 0, 0);
        content.addView(label, ui.fill(22));
    }

    private void hint(String text) {
        TextView view = ui.text(text, 13, ui.regular, ui.muted);
        view.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        content.addView(view, ui.fill(18));
    }

    /** An option card: name, description, optional swatches, and a ring on the right. */
    private void option(String name, String description, int[] swatches, boolean selected, boolean enabled, Runnable action) {
        LinearLayout card = new LinearLayout(activity);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        card.setBackground(ui.rounded(ui.card, 14));
        card.setClipToOutline(true);
        card.setAlpha(enabled ? 1f : 0.55f);
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(ui.text(name, 16, ui.bold, ui.strong));
        if (description != null && !description.isEmpty()) {
            TextView detail = ui.text(description, 13, ui.regular, ui.muted);
            detail.setMaxLines(2);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(detail);
        }
        if (swatches != null) {
            LinearLayout dots = ui.swatches(swatches);
            texts.addView(dots, ui.fill(10));
        }
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textParams.rightMargin = ui.dp(12);
        card.addView(texts, textParams);
        card.addView(ui.ring(selected, enabled));
        card.setContentDescription(name + (selected ? ", selected" : ""));
        if (enabled && action != null) ui.pressable(card, action);
        content.addView(card, ui.fill(content.getChildCount() <= 1 ? 4 : 10));
    }

    private void restartBanner() {
        LinearLayout box = new LinearLayout(activity);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12));
        box.setBackground(ui.outlined(ui.card, ui.brand, 14));
        box.addView(ui.text("Restart to repaint every screen.", 14, ui.medium, ui.text),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView button = ui.text("Restart", 14, ui.bold, ui.onBrand);
        button.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        button.setBackground(ui.rounded(ui.brand, 8));
        button.setClipToOutline(true);
        ui.pressable(button, this::restart);
        box.addView(button);
        content.addView(box, ui.fill(4));
    }

    private void notice(String text, boolean error) {
        TextView view = ui.text(text, 14, ui.regular, error ? ui.critical : ui.text);
        view.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        view.setBackground(ui.rounded(ui.card, 14));
        content.addView(view, ui.fill(8));
    }

    // ---- sheets ---------------------------------------------------------------------------------------------------

    /** The gear: every way to add themes, and the installed list. */
    private void addSheet() {
        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        Dialog sheet = ui.sheet("Add themes", rows);
        ui.sheetRow(rows, "ic_mana_cloud_upload", "Import a file",
                "A theme package (.zip) or a theme JSON from your device.", ui.strong, () -> {
                    sheet.dismiss();
                    importFile();
                });
        ui.sheetRow(rows, "ic_mana_browser_link", "Import from a link",
                "A link to a theme package or a theme JSON.", ui.strong, () -> {
                    sheet.dismiss();
                    linkSheet();
                });
        String clip = clipboard();
        boolean hasJson = clip != null && clip.startsWith("{");
        ui.sheetRow(rows, "ic_mana_angle_brackets", "Paste theme JSON",
                hasJson ? "Your clipboard holds a theme. Tap to import it." : "Copy a theme's JSON first, then tap here.",
                hasJson ? ui.strong : ui.muted, () -> {
                    sheet.dismiss();
                    pasteJson();
                });
        int installed = themes.repository().list(new ArrayList<>()).size();
        ui.sheetRow(rows, "ic_mana_collection", "Installed themes",
                installed == 0 ? "Nothing installed yet." : installed + " installed. Remove the ones you do not use.",
                ui.strong, () -> {
                    sheet.dismiss();
                    installedSheet();
                });
        TextView note = ui.text("Works with Sabicord theme packages and with Vendetta, Bunny and Sabicord theme JSON. "
                + "Valenced theme plugins are converted into packages with tools/theme-pack.mjs.", 12, ui.regular, ui.muted);
        note.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        rows.addView(note, ui.fill(14));
        sheet.show();
    }

    private void linkSheet() {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        EditText input = new EditText(activity);
        input.setHint("https://...");
        input.setHintTextColor(ui.muted);
        input.setTextColor(ui.strong);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (ui.regular != null) input.setTypeface(ui.regular);
        input.setBackground(ui.outlined(ui.card, ui.border | 0xff000000, 10));
        input.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        String clip = clipboard();
        if (clip != null && clip.startsWith("http")) input.setText(clip);
        body.addView(input, ui.fill(0));
        TextView button = ui.text("Import", 16, ui.bold, ui.onBrand);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, ui.dp(12), 0, ui.dp(12));
        button.setBackground(ui.rounded(ui.brand, 10));
        button.setClipToOutline(true);
        body.addView(button, ui.fill(12));
        Dialog sheet = ui.sheet("Import from a link", body);
        ui.pressable(button, () -> {
            String link = input.getText().toString().trim();
            if (link.isEmpty()) return;
            sheet.dismiss();
            background(() -> themes.repository().install(Files.download(link)).name);
        });
        sheet.show();
    }

    private void installedSheet() {
        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        Dialog sheet = ui.sheet("Installed themes", rows);
        List<ThemePackage> packages = themes.repository().list(new ArrayList<>());
        if (packages.isEmpty()) rows.addView(ui.text("Nothing installed yet.", 14, ui.regular, ui.muted));
        for (ThemePackage pack : packages) {
            String details = (pack.version.isEmpty() ? "" : "v" + pack.version + "  ")
                    + (pack.authors.isEmpty() ? "" : "by " + TextUtils.join(", ", pack.authors));
            View row = ui.sheetRow(rows, null, pack.name, details.isEmpty() ? null : details, ui.strong, null);
            TextView remove = ui.text("Remove", 14, ui.bold, ui.critical);
            remove.setPadding(ui.dp(12), ui.dp(8), ui.dp(4), ui.dp(8));
            ui.pressable(remove, () -> {
                sheet.dismiss();
                confirmRemove(pack);
            });
            ((LinearLayout) row).addView(remove);
        }
        sheet.show();
    }

    private void confirmRemove(ThemePackage pack) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(ui.text("Its themes and packs are deleted from this device.", 14, ui.regular, ui.text));
        Dialog sheet = ui.sheet("Remove " + pack.name + "?", body);
        TextView remove = ui.text("Remove", 16, ui.bold, ui.onBrand);
        remove.setGravity(Gravity.CENTER);
        remove.setPadding(0, ui.dp(12), 0, ui.dp(12));
        remove.setBackground(ui.rounded(ui.critical | 0xff000000, 10));
        remove.setClipToOutline(true);
        ui.pressable(remove, () -> {
            sheet.dismiss();
            try {
                Themes.Selection picked = themes.colors();
                themes.repository().remove(pack.id);
                themes.forget(pack.id);
                changed |= picked != null && picked.pack.equals(pack.id);
                show(pack.name + " was removed.", false);
            } catch (Exception e) {
                diagnostics.error("remove package", e);
                show("Could not remove " + pack.name + ": " + e.getMessage(), true);
            }
        });
        body.addView(remove, ui.fill(16));
        TextView cancel = ui.text("Cancel", 16, ui.medium, ui.text);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, ui.dp(12), 0, ui.dp(12));
        cancel.setBackground(ui.rounded(ui.card, 10));
        cancel.setClipToOutline(true);
        ui.pressable(cancel, sheet::dismiss);
        body.addView(cancel, ui.fill(8));
        sheet.show();
    }

    // ---- actions --------------------------------------------------------------------------------------------------

    private void select(String pack, String group, String theme) {
        try {
            if (pack == null) themes.resetColors();
            else themes.selectColors(pack, group, theme);
            changed = true;
            message = null;
        } catch (Exception e) {
            diagnostics.error("select theme", e);
            message = "Could not apply the theme: " + e.getMessage();
            messageIsError = true;
        }
        render();
    }

    private void importFile() {
        try {
            FilePicker.open(activity, uri -> background(() -> {
                try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("the file could not be opened");
                    return themes.repository().install(Files.read(in)).name;
                }
            }));
        } catch (Exception e) {
            diagnostics.error("file picker", e);
            show("Could not open the file picker: " + e.getMessage(), true);
        }
    }

    private void pasteJson() {
        String clip = clipboard();
        if (clip == null || !clip.startsWith("{")) {
            show("Your clipboard has no theme JSON. Copy the theme's JSON, then try again.", true);
            return;
        }
        background(() -> themes.repository().install(clip.getBytes(StandardCharsets.UTF_8)).name);
    }

    private interface Job { String run() throws Exception; }

    /** Runs an import off the main thread, then shows its result. */
    private void background(Job job) {
        show("Importing...", false);
        new Thread(() -> {
            String result;
            boolean error = false;
            try {
                result = job.run() + " was installed. Pick it below.";
            } catch (Exception e) {
                diagnostics.error("import", e);
                result = "Import failed: " + e.getMessage();
                error = true;
            }
            String text = result;
            boolean failed = error;
            main.post(() -> show(text, failed));
        }, "sabicord-import").start();
    }

    private void show(String text, boolean error) {
        message = text;
        messageIsError = error;
        if (dialog != null && dialog.isShowing()) render();
    }

    /** Relaunches Discord: colours already on screen were painted before the change. */
    private void restart() {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(activity.getPackageName());
        if (launch == null) return;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        activity.finishAffinity();
        activity.startActivity(launch);
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    // ---- helpers --------------------------------------------------------------------------------------------------

    private String clipboard() {
        ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = manager == null ? null : manager.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0 || clip.getItemAt(0).getText() == null) return null;
        return clip.getItemAt(0).getText().toString().trim();
    }

    private static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
