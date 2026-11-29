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

import app.sabicord.motion.Motion;

import app.sabicord.Diagnostics;
import app.sabicord.HostedCatalog;
import app.sabicord.ReleaseChannels;
import app.sabicord.plugins.Avatars;
import app.sabicord.plugins.CoreUpdates;
import app.sabicord.plugins.DeepLink;
import app.sabicord.plugins.PluginRepository;
import app.sabicord.plugins.PluginRuntime;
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
        ICONS("Icons", "ic_mana_sticker_small"), EMOJI("Emoji", "ic_mana_emoji_grinning_face"),
        FONT_FAMILIES("Font by font", null), PLUGINS("Plugins", null);

        final String title;
        final String icon;

        Page(String title, String icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    private final Themes themes;
    private final PluginRepository plugins;
    private final Avatars avatars;
    private final PluginRuntime runtime;
    private final long phoenixBuild;
    private final CoreUpdates coreUpdates;
    private boolean pluginChanging;
    private final Diagnostics diagnostics;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Activity activity;
    private Ui ui;
    private Dialog dialog;
    private Dialog pluginDialog;
    private String pluginDialogOwner;
    private LinearLayout content;
    private Page page = Page.CUSTOMIZATION;
    private boolean changed;
    private String message;
    private boolean messageIsError;
    /** Android 13+ back callback, registered while a Customization sub-page shows. */
    private Object backCallback;

    public ThemesPage(Themes themes, PluginRepository plugins, PluginRuntime runtime, Avatars avatars,
                      Diagnostics diagnostics, long phoenixBuild, CoreUpdates coreUpdates) {
        this.avatars = avatars;
        this.themes = themes;
        this.plugins = plugins;
        this.runtime = runtime;
        this.diagnostics = diagnostics;
        this.phoenixBuild = phoenixBuild;
        this.coreUpdates = coreUpdates;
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
            go(parent());
            return true;
        });
        render();
        dialog.show();
    }

    /** The page Back returns to, or null when Back closes. */
    private Page parent() {
        switch (page) {
            case COLORS: case FONTS: case ICONS: case EMOJI: return Page.CUSTOMIZATION;
            case FONT_FAMILIES: return Page.FONTS;
            default: return null;
        }
    }

    private boolean isSubPage() { return parent() != null; }

    private void go(Page next) {
        boolean back = next == parent();
        page = next;
        message = null;
        render();
        ((ScrollView) content.getParent()).scrollTo(0, 0);
        content.animate().cancel();
        content.setTranslationX(0);
        content.setAlpha(1);
        if (Motion.enabled()) {
            int direction = content.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
            content.setTranslationX(ui.dp(back ? -16 : 16) * direction);
            content.setAlpha(.82f);
            Motion.transition(content, 240).translationX(0).alpha(1).start();
        }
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
        if (changed) restartBanner();
        if (message != null) notice(message, messageIsError);

        List<String> errors = new ArrayList<>();
        List<ThemePackage> packages = themes.repository().list(errors);
        switch (page) {
            case CUSTOMIZATION: customization(); break;
            case COLORS: colors(packages); break;
            case FONTS: fonts(packages); break;
            case FONT_FAMILIES: fontFamilies(packages); break;
            case ICONS: icons(packages); break;
            case EMOJI: emoji(packages); break;
            default: plugins();
        }
        for (String error : errors) hint("Could not read " + error);
        updateBack();
    }

    private void updateBack() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        android.window.OnBackInvokedDispatcher dispatcher = dialog.getOnBackInvokedDispatcher();
        if (isSubPage() && backCallback == null) {
            android.window.OnBackInvokedCallback callback = () -> go(parent());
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
        String[] values = {themes.activeName(), themes.packName(Themes.FONTS), themes.packName(Themes.ICONS),
                themes.packName(Themes.EMOJI)};
        Page[] pages = {Page.COLORS, Page.FONTS, Page.ICONS, Page.EMOJI};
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
        hint("Colors change live. Fonts and icons apply after a restart.");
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

    /** Icon packs: Discord's, then every pack the installed packages bring. Applies after a restart. */
    private void icons(List<ThemePackage> packages) {
        Themes.Selection picked = themes.iconSelection();
        option("Discord", "Default Discord icons.", null, picked == null, true, () -> apply(() -> themes.selectIconPack(null, null, null)));
        int count = 0;
        for (ThemePackage pack : packages) {
            for (ThemePackage.Group group : pack.groups.values()) {
                if (group.iconPacks.isEmpty()) continue;
                heading(group.name);
                for (ThemePackage.Entry entry : group.iconPacks.values()) {
                    count++;
                    option(entry.name, entry.description, null, picked != null && picked.is(pack.id, group.id, entry.id), true,
                            () -> apply(() -> themes.selectIconPack(pack.id, group.id, entry.id)));
                }
            }
        }
        hint(count == 0 ? "Install an icon pack to see it here. Tap the gear to import one." : "Icon packs apply after a restart.");
    }

    /** Emoji packs: Discord's Twemoji, then every pack the installed packages and plugins bring. */
    private void emoji(List<ThemePackage> packages) {
        Themes.Selection picked = themes.emojiSelection();
        option("Discord", "Default Discord emoji.", null, picked == null, true, () -> apply(() -> themes.selectEmojiPack(null, null, null)));
        int count = 0;
        for (ThemePackage pack : packages) {
            for (ThemePackage.Group group : pack.groups.values()) {
                if (group.emojiPacks.isEmpty()) continue;
                heading(group.name);
                for (ThemePackage.Entry entry : group.emojiPacks.values()) {
                    count++;
                    option(entry.name, entry.description, null, picked != null && picked.is(pack.id, group.id, entry.id), true,
                            () -> apply(() -> themes.selectEmojiPack(pack.id, group.id, entry.id)));
                }
            }
        }
        hint(count == 0 ? "Install an emoji pack to see it here. Tap the gear to import one." : "Emoji packs apply after a restart.");
    }

    /** Installed plugins: turn them on or off, or remove them. Changes apply after a restart. */
    private void plugins() {
        List<String> errors = new ArrayList<>();
        List<PluginRepository.Plugin> installed = plugins.list(errors);
        java.util.Set<String> running = new java.util.HashSet<>();
        for (PluginRepository.Plugin plugin : runtime.running()) running.add(plugin.id);
        for (PluginRepository.Plugin plugin : installed) {
            LinearLayout card = new LinearLayout(activity);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(ui.dp(16), ui.dp(14), ui.dp(12), ui.dp(14));
            card.setBackground(ui.rounded(ui.card, 14));
            card.setClipToOutline(true);
            LinearLayout texts = new LinearLayout(activity);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(ui.text(plugin.name, 16, ui.bold, ui.strong));
            if (!plugin.description.isEmpty()) {
                TextView description = ui.text(plugin.description, 13, ui.regular, ui.muted);
                description.setMaxLines(3);
                description.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(description);
            }
            avatars.want(plugin.people);
            List<String> names = new ArrayList<>();
            for (PluginRepository.Person person : plugin.people) names.add(person.name);
            String details = (plugin.version.isEmpty() ? "" : "v" + plugin.version + "  ")
                    + (names.isEmpty() ? "" : "by " + TextUtils.join(", ", names));
            String kind = plugin.sabicord ? "" : "Valenced plugin: its themes and packs work, the rest needs Valenced.";
            if (!details.isEmpty()) texts.addView(ui.text(details.trim(), 12, ui.regular, ui.muted), ui.fill(6));
            if (!kind.isEmpty()) texts.addView(ui.text(kind, 12, ui.regular, ui.muted), ui.fill(2));
            for (String selector : runtime.missingSelectors(plugin.id)) {
                texts.addView(ui.text("UI selector not found: " + selector, 12, ui.regular, ui.critical), ui.fill(2));
            }
            if (plugins.isEnabled(plugin.id) != running.contains(plugin.id)) {
                texts.addView(ui.text("Restart to " + (plugins.isEnabled(plugin.id) ? "load" : "unload") + " it.", 12, ui.medium, ui.brand), ui.fill(4));
            }
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            textParams.rightMargin = ui.dp(8);
            card.addView(texts, textParams);
            android.widget.Switch toggle = ui.toggle(plugins.isEnabled(plugin.id));
            toggle.setContentDescription(plugin.name + " on");
            toggle.setEnabled(!pluginChanging);
            toggle.setOnCheckedChangeListener((view, on) -> changePlugin("Updating plugin…", () -> {
                runtime.setEnabled(plugin, on);
                if (!runtime.canReload(plugin)) {
                    changed = true;
                    return "Restart to apply the plugin change.";
                }
                return plugin.name + (on ? " enabled." : " disabled.");
            }));
            card.addView(toggle);
            card.setContentDescription(plugin.name);
            if (running.contains(plugin.id) && runtime.hasSettings(plugin.id)) {
                texts.addView(ui.text("Tap for settings", 12, ui.medium, ui.brand), ui.fill(4));
                ui.pressable(card, () -> pluginSettings(plugin));
            }
            card.setOnLongClickListener(v -> {
                pluginInfo(plugin);
                return true;
            });
            content.addView(card, ui.fill(content.getChildCount() <= 1 ? 4 : 10));
        }
        for (String error : errors) hint("Could not read " + error);
        hint(installed.isEmpty()
                ? "No plugins yet. Tap the gear to import a plugin ZIP (Sabicord or Valenced)."
                : "Long-press a plugin to see who made it or to remove it.");
    }

    /** A plugin's settings page. The plugin describes it; it is drawn again from a fresh description after each change. */
    private void pluginSettings(PluginRepository.Plugin plugin) {
        pluginSettings(plugin, ui, false);
    }

    public void openPluginSettings(PluginRepository.Plugin plugin, View from) {
        Activity host = activityOf(from.getContext());
        if (host == null || host.isFinishing() || host.isDestroyed() || !from.isAttachedToWindow()
                || !runtime.hasSettings(plugin.id)) return;
        pluginSettings(plugin, new Ui(host, themes.active()), true);
    }

    public void closePluginSettings(String pluginId) {
        if (pluginDialog != null && pluginId.equals(pluginDialogOwner)) pluginDialog.dismiss();
    }

    private void pluginSettings(PluginRepository.Plugin plugin, Ui ui, boolean fromSurface) {
        if (pluginDialog != null && pluginDialog.isShowing()) return;
        LinearLayout rows = new LinearLayout(ui.activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        Dialog sheet = ui.sheet(plugin.name, rows);
        Runnable[] draw = new Runnable[1];
        PluginPage drawer = new PluginPage(ui, (callback, json) -> runtime.callback(callback, json, () -> main.post(draw[0])));
        runtime.setPickers(new PluginPickers(ui, diagnostics, () -> main.post(draw[0])));
        draw[0] = () -> {
            try {
                String tree = runtime.settings(plugin.id, fromSurface);
                if (tree == null) return;
                rows.removeAllViews();
                drawer.render(rows, new org.json.JSONObject(tree));
            } catch (Exception e) {
                diagnostics.error("plugin settings", e);
            }
        };
        pluginDialog = sheet;
        pluginDialogOwner = plugin.id;
        sheet.setOnDismissListener(ignored -> {
            if (pluginDialog == sheet) {
                pluginDialog = null;
                pluginDialogOwner = null;
            }
        });
        draw[0].run();
        sheet.show();
    }

    /** Who made a plugin (developer, then contributors, with their avatars) and its Remove button. */
    private void pluginInfo(PluginRepository.Plugin plugin) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        Dialog sheet = ui.sheet(plugin.name, body);
        java.util.Map<String, ImageView> avatarViews = new java.util.LinkedHashMap<>();
        for (PluginRepository.Person person : plugin.people) {
            // Discord's own profile sheet does the lookup: the row opens it.
            View row = ui.sheetRow(body, null, person.name, person.developer ? "Developer" : "Contributor", ui.strong,
                    person.userId.isEmpty() ? null : () -> {
                        sheet.dismiss();
                        if (dialog != null) dialog.dismiss();
                        DeepLink.open("users/" + person.userId, diagnostics);
                    });
            ImageView avatar = new ImageView(activity);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.setBackground(ui.rounded(ui.border | 0xff000000, 20));
            avatar.setClipToOutline(true);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40));
            size.rightMargin = ui.dp(14);
            ((LinearLayout) row).addView(avatar, 0, size);
            if (!person.userId.isEmpty()) {
                avatarViews.put(person.userId, avatar);
                avatars.load(person.userId, avatar::setImageBitmap);
            }
        }
        List<String> ids = new ArrayList<>(avatarViews.keySet());
        // Anyone Discord has not shown yet: look them up now and swap their avatar in.
        avatars.resolve(activity, ids, id -> avatars.load(id, avatarViews.get(id)::setImageBitmap));
        TextView note = ui.text("Removing deletes its files and saved settings from this device.", 12, ui.regular, ui.muted);
        note.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        body.addView(note, ui.fill(plugin.people.isEmpty() ? 0 : 14));
        TextView remove = ui.text("Remove plugin", 16, ui.bold, ui.critical | 0xff000000);
        remove.setGravity(Gravity.CENTER);
        remove.setPadding(0, ui.dp(14), 0, ui.dp(14));
        remove.setBackground(ui.rounded(ui.card, 12));
        remove.setClipToOutline(true);
        remove.setContentDescription("Remove " + plugin.name);
        ui.pressable(remove, () -> {
            sheet.dismiss();
            changePlugin("Removing plugin…", () -> {
                if (runtime.running().stream().anyMatch(active -> active.id.equals(plugin.id))) runtime.setEnabled(plugin, false);
                plugins.remove(plugin.id);
                return plugin.name + " removed.";
            });
        });
        body.addView(remove, ui.fill(10));
        sheet.show();
    }

    /** Fonts, as in Valenced: a section per role (sans serif, monospace), each with Discord's and the packs for it. */
    private void fonts(List<ThemePackage> packages) {
        int count = 0;
        for (String role : new String[] {Themes.SANS, Themes.MONO}) {
            eyebrow(Themes.SANS.equals(role) ? "Sans serif" : "Monospace");
            Themes.Selection picked = themes.fontRoleSelection(role);
            option("Discord", picked == Themes.CUSTOM ? "Picked font by font. Pick one here to use it for all of them."
                            : Themes.SANS.equals(role) ? "gg sans, Discord's own font." : "gg mono, Discord's code font.",
                    null, picked == null, true, () -> apply(() -> themes.selectFontRole(role, null, null, null)));
            for (ThemePackage pack : packages) {
                for (ThemePackage.Group group : pack.groups.values()) {
                    boolean headed = false;
                    for (ThemePackage.Entry entry : group.fontPacks.values()) {
                        if (!providesRole(pack, group, entry, role)) continue;
                        if (!headed) heading(group.name);
                        headed = true;
                        count++;
                        boolean selected = picked != null && picked != Themes.CUSTOM && picked.is(pack.id, group.id, entry.id);
                        option(entry.name, entry.description, null, selected, true,
                                () -> apply(() -> themes.selectFontRole(role, pack.id, group.id, entry.id)));
                    }
                }
            }
        }
        if (count > 0) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(ui.rounded(ui.card, 14));
            card.setClipToOutline(true);
            navigationRow(card, "Font by font", null, Page.FONT_FAMILIES);
            content.addView(card, ui.fill(22));
        }
        hint(count == 0 ? "Install a font pack to see it here. Tap the gear to import one." : "Font packs apply after a restart.");
    }

    /** Every family the installed packs define, grouped by role; tapping one picks its source. */
    private void fontFamilies(List<ThemePackage> packages) {
        java.util.Map<String, Themes.Selection> picked = themes.fontFamilies();
        java.util.TreeMap<String, java.util.List<String>> byRole = new java.util.TreeMap<>();
        java.util.Set<String> families = new java.util.TreeSet<>(picked.keySet());
        for (ThemePackage pack : packages) for (ThemePackage.Group group : pack.groups.values())
            for (ThemePackage.Entry entry : group.fontPacks.values())
                families.addAll(themes.packFamilies(new Themes.Selection(pack.id, group.id, entry.id)));
        for (String family : families) {
            String role = Themes.fontRoleOf(family);
            String label = Themes.SANS.equals(role) ? "1Sans serif" : Themes.MONO.equals(role) ? "2Monospace" : "3Other fonts";
            byRole.computeIfAbsent(label, k -> new java.util.ArrayList<>()).add(family);
        }
        for (java.util.Map.Entry<String, java.util.List<String>> section : byRole.entrySet()) {
            eyebrow(section.getKey().substring(1));
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(ui.rounded(ui.card, 14));
            card.setClipToOutline(true);
            for (String family : section.getValue()) {
                Themes.Selection source = picked.get(family);
                String value = source == null ? "Discord" : themes.entryName(source, Themes.FONTS);
                if (card.getChildCount() > 0) divider(card);
                LinearLayout row = valueRow(card, family, value == null ? "Discord" : value);
                ui.pressable(row, () -> familySheet(packages, family));
            }
            content.addView(card, ui.fill(4));
        }
        hint("Each font Discord asks for can come from a different pack. Font packs apply after a restart.");
    }

    /** The sources one family can come from. */
    private void familySheet(List<ThemePackage> packages, String family) {
        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        Dialog sheet = ui.sheet(family, rows);
        Themes.Selection current = themes.fontFamilies().get(family);
        sheetOption(rows, "Discord", current == null, () -> {
            sheet.dismiss();
            apply(() -> themes.selectFontFamily(family, null, null, null));
        });
        for (ThemePackage pack : packages) for (ThemePackage.Group group : pack.groups.values())
            for (ThemePackage.Entry entry : group.fontPacks.values()) {
                Themes.Selection source = new Themes.Selection(pack.id, group.id, entry.id);
                if (!themes.packFamilies(source).contains(family)) continue;
                sheetOption(rows, entry.name, current != null && current.is(pack.id, group.id, entry.id), () -> {
                    sheet.dismiss();
                    apply(() -> themes.selectFontFamily(family, pack.id, group.id, entry.id));
                });
            }
        sheet.show();
    }

    private void sheetOption(LinearLayout rows, String name, boolean selected, Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        row.setBackground(ui.rounded(ui.card, 12));
        row.setClipToOutline(true);
        row.addView(ui.text(name, 16, ui.medium, ui.strong), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(ui.ring(selected, true));
        ui.pressable(row, action);
        rows.addView(row, ui.fill(rows.getChildCount() == 0 ? 0 : 8));
    }

    private boolean providesRole(ThemePackage pack, ThemePackage.Group group, ThemePackage.Entry entry, String role) {
        for (String family : themes.packFamilies(new Themes.Selection(pack.id, group.id, entry.id))) {
            if (role.equals(Themes.fontRoleOf(family))) return true;
        }
        return false;
    }

    private interface Change { void run() throws Exception; }

    /** Saves a font or icon pick; it applies after a restart. */
    private void apply(Change change) {
        try {
            change.run();
            changed = true;
            message = null;
        } catch (Exception e) {
            diagnostics.error("pick pack", e);
            message = "Could not pick the pack: " + e.getMessage();
            messageIsError = true;
        }
        render();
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
            if (isSubPage()) go(parent());
            else dialog.dismiss();
        });
        bar.addView(back);
        bar.addView(ui.text(page.title, 18, ui.bold, ui.strong),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (page != Page.CUSTOMIZATION) {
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

    /** A section label like Valenced's eyebrow (font role). */
    private void eyebrow(String title) {
        TextView label = ui.text(title.toUpperCase(java.util.Locale.ROOT), 12, ui.bold, ui.muted);
        label.setPadding(ui.dp(4), 0, 0, ui.dp(2));
        content.addView(label, ui.fill(content.getChildCount() <= 1 ? 4 : 22));
    }

    private void divider(LinearLayout card) {
        View line = new View(activity);
        line.setBackgroundColor(ui.border);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        params.leftMargin = ui.dp(16);
        card.addView(line, params);
    }

    /** A settings-style row: label, value, chevron. */
    private LinearLayout valueRow(LinearLayout card, String label, String value) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), 0, ui.dp(12), 0);
        row.setMinimumHeight(ui.dp(52));
        row.addView(ui.text(label, 15, ui.medium, ui.strong), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null) row.addView(ui.text(value, 14, ui.regular, ui.muted));
        TextView chevron = ui.text("\u203a", 22, ui.medium, ui.muted);
        chevron.setPadding(ui.dp(10), 0, ui.dp(4), ui.dp(2));
        row.addView(chevron);
        row.setContentDescription(label);
        card.addView(row);
        return row;
    }

    private void navigationRow(LinearLayout card, String label, String value, Page target) {
        ui.pressable(valueRow(card, label, value), () -> go(target));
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
        box.addView(ui.text("Restart Discord to apply your changes.", 14, ui.medium, ui.text),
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
                    linkSheet("Import from a link", "https://...", "", "Import",
                            link -> background(() -> installAny(Files.download(link))));
                });
        ui.sheetRow(rows, "ic_mana_browser_link", "Update from a catalog",
                "Update installed plugins and themes from a trusted catalog.", ui.strong, () -> {
                    sheet.dismiss();
                    linkSheet("Update from a catalog", "https://…/index.json", ReleaseChannels.ADDON_CATALOG, "Check for updates",
                            link -> changePlugin("Checking the add-on catalog…", () -> updateAddOns(link)));
                });
        if (coreUpdates.enabled()) {
            ui.sheetRow(rows, "ic_mana_cloud_upload", "Update Sabicord core",
                    "Stage a signed bundle for the next launch.", ui.strong, () -> {
                        sheet.dismiss();
                        linkSheet("Update Sabicord core", "https://…/core.json", ReleaseChannels.CORE_MANIFEST, "Check for update",
                                link -> changePlugin("Checking the core update…", () -> {
                                    long version = coreUpdates.stage(link);
                                    changed = true;
                                    return "Staged core bundle " + version + ". Restart to apply.";
                                }));
                    });
        }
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
        TextView note = ui.text("Works with plugin ZIPs (Sabicord and Valenced), theme packages, and Vendetta, Bunny and "
                + "Sabicord theme JSON.", 12, ui.regular, ui.muted);
        note.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        rows.addView(note, ui.fill(14));
        sheet.show();
    }

    private void linkSheet(String title, String hint, String defaultUrl, String actionLabel,
                           java.util.function.Consumer<String> submit) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        EditText input = new EditText(activity);
        input.setHint(hint);
        input.setHintTextColor(ui.muted);
        input.setTextColor(ui.strong);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (ui.regular != null) input.setTypeface(ui.regular);
        input.setBackground(ui.outlined(ui.card, ui.border | 0xff000000, 10));
        input.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        if (!defaultUrl.isEmpty()) {
            input.setText(defaultUrl);
        } else {
            String clip = clipboard();
            if (clip != null && clip.startsWith("http")) input.setText(clip);
        }
        body.addView(input, ui.fill(0));
        TextView button = ui.text(actionLabel, 16, ui.bold, ui.onBrand);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, ui.dp(12), 0, ui.dp(12));
        button.setBackground(ui.rounded(ui.brand, 10));
        button.setClipToOutline(true);
        body.addView(button, ui.fill(12));
        Dialog sheet = ui.sheet(title, body);
        ui.pressable(button, () -> {
            String link = input.getText().toString().trim();
            if (link.isEmpty()) return;
            sheet.dismiss();
            submit.accept(link);
        });
        sheet.show();
    }

    private String updateAddOns(String link) throws Exception {
        HostedCatalog.Result result = HostedCatalog.update(link, phoenixBuild, plugins, themes.repository());
        if (result.updated > 0) changed = true;
        String summary = result.updated == 0 ? "No compatible updates installed."
                : "Updated " + result.updated + (result.updated == 1 ? " add-on." : " add-ons.") + " Restart to apply.";
        if (!result.failures.isEmpty()) throw new IOException(summary + " " + String.join("\n", result.failures));
        return summary;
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
            if (pack.fromPlugin) {
                // A plugin's packs come and go with the plugin.
                ((LinearLayout) row).addView(ui.text("Plugin", 13, ui.medium, ui.muted));
                continue;
            }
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
                    return installAny(Files.read(in));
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
        background(() -> installAny(clip.getBytes(StandardCharsets.UTF_8)));
    }

    private interface Job { String run() throws Exception; }

    private void changePlugin(String pending, Job job) {
        if (pluginChanging) return;
        pluginChanging = true;
        background(pending, () -> {
            try {
                return job.run();
            } finally {
                main.post(() -> pluginChanging = false);
            }
        });
    }

    /** Installs a plugin ZIP or a theme package/JSON and says what happened. */
    private String installAny(byte[] data) throws Exception {
        if (PluginRepository.isPlugin(data)) {
            PluginRepository.Plugin plugin = plugins.install(data);
            changed = true;
            return plugin.name + " was installed. Restart to load it.";
        }
        return themes.repository().install(data).name + " was installed. Pick it below.";
    }

    /** Runs an import off the main thread, then shows its result. */
    private void background(Job job) {
        background("Importing...", job);
    }

    private void background(String pending, Job job) {
        show(pending, false);
        new Thread(() -> {
            String result;
            boolean error = false;
            try {
                result = job.run();
            } catch (Exception e) {
                diagnostics.error(pending, e);
                result = "Could not complete the change: " + e.getMessage();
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

    static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
