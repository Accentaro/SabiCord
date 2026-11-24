package app.sabicord.themes;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.util.DisplayMetrics;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import app.sabicord.Diagnostics;
import app.sabicord.plugins.Decorate;
import app.sabicord.theme.CompiledTheme;
import app.sabicord.theme.Recolour;
import app.sabicord.theme.Stock;
import app.sabicord.theme.Surfaces;
import app.sabicord.theme.ThemeCompiler;
import app.sabicord.theme.ThemeSurfaceRules;

/**
 * The themes core: installed packages, the user's selection ({@code files/sabicord/themes/state.json}) and the theme
 * the op stream is painted with. Like Valenced, there is one selection per kind: colours, icons and fonts. Icons and
 * fonts are listed and stored but not applied yet.
 */
public final class Themes {
    /** A picked entry: package, group and entry id. */
    public static final class Selection {
        public final String pack;
        public final String group;
        public final String id;

        public Selection(String pack, String group, String id) {
            this.pack = pack;
            this.group = group;
            this.id = id;
        }

        public boolean is(String pack, String group, String id) {
            return this.pack.equals(pack) && this.group.equals(group) && this.id.equals(id);
        }
    }

    private final ThemeRepository repository;
    private final File stateFile;
    private final Recolour recolour;
    private final Surfaces surfaces;
    private final ThemeSurfaceRules surfaceRules;
    private final Diagnostics diagnostics;
    private JSONObject state = new JSONObject();
    /**
     * The selected theme compiled for each base ({@link Stock#BASES} order), filled as bases are needed: a launch compiles
     * the base the guest painted last time, not all of them.
     */
    private CompiledTheme[] compiled = new CompiledTheme[Stock.BASES.length];
    private ThemeDefinition definition;
    private File themeDirectory;
    private Bitmap artwork;
    /** The base the guest paints with, from {@link app.sabicord.theme.BaseDetector}; Ash until a batch shows otherwise. */
    private volatile int base = Stock.baseIndex("dark");

    public Themes(File root, Recolour recolour, Surfaces surfaces, ThemeSurfaceRules surfaceRules, Diagnostics diagnostics) {
        this.repository = new ThemeRepository(root);
        this.stateFile = new File(root, "state.json");
        this.recolour = recolour;
        this.surfaces = surfaces;
        this.surfaceRules = surfaceRules;
        this.diagnostics = diagnostics;
    }

    public ThemeRepository repository() { return repository; }

    /** The theme the op stream is painted with. */
    public CompiledTheme active() { return recolour.theme(); }

    public String baseName() { return Stock.BASES[base]; }

    /** Called when a batch shows the guest painting with another base. Returns true when the base changed. */
    public synchronized boolean setBase(int detected) {
        if (detected < 0 || detected == base) return false;
        base = detected;
        apply();
        try {
            state.put("base", Stock.BASES[detected]);
            save();
        } catch (Exception e) {
            diagnostics.error("themes state not saved", e);
        }
        return true;
    }

    /** Tokens previewed as colour dots: brand, two surfaces, text, link. */
    private static final String[] SWATCH_TOKENS = {"BACKGROUND_BRAND", "BACKGROUND_BASE_LOW", "BACKGROUND_BASE_LOWEST",
            "TEXT_STRONG", "TEXT_LINK"};

    /** Preview colours of a theme, or of Discord's own colours when {@code pack} is null. */
    public int[] swatches(String pack, String group, String theme) {
        CompiledTheme compiled = CompiledTheme.NONE;
        if (pack != null) {
            try {
                compiled = ThemeCompiler.compile(repository.get(pack).theme(group, theme), Stock.BASES[base], null);
            } catch (Exception e) {
                diagnostics.error("preview " + pack + "/" + group + "/" + theme, e);
            }
        }
        int[] colours = new int[SWATCH_TOKENS.length];
        for (int i = 0; i < colours.length; i++) {
            Long stock = Stock.get().resolve(SWATCH_TOKENS[i], base);
            colours[i] = compiled.token(SWATCH_TOKENS[i], stock == null ? 0xff000000 : (int) (long) stock) | 0xff000000;
        }
        return colours;
    }

    /** The picked colour theme's name, for the Settings row. */
    public synchronized String activeName() {
        Selection selection = selection("colors");
        if (selection == null) return "Discord";
        try {
            ThemePackage.Group group = repository.get(selection.pack).groups.get(selection.group);
            ThemePackage.Entry entry = group == null ? null : group.themes.get(selection.id);
            return entry == null ? "Discord" : entry.name;
        } catch (Exception e) {
            return "Discord";
        }
    }

    /** Reads the saved selection and paints with it. */
    public synchronized void load() {
        try {
            if (stateFile.isFile()) state = new JSONObject(Files.readText(stateFile));
            int last = Stock.baseIndex(state.optString("base", ""));
            if (last >= 0) base = last;
        } catch (Exception e) {
            diagnostics.error("themes state unreadable", e);
            state = new JSONObject();
        }
        activate();
    }

    /** The picked colour theme, or null for Discord's colours. */
    public synchronized Selection colors() { return selection("colors"); }

    public synchronized void selectColors(String pack, String group, String theme) throws Exception {
        state.put("colors", new JSONObject().put("package", pack).put("group", group).put("id", theme));
        save();
        activate();
    }

    public synchronized void resetColors() throws Exception {
        state.remove("colors");
        save();
        activate();
    }

    /** Pack kinds besides colours; applied at the next launch. */
    public static final String ICONS = "icons", FONTS = "fonts", EMOJI = "emoji";
    /** Font roles, as in Valenced. */
    public static final String SANS = "sans", MONO = "mono";
    /** Marks fonts picked font by font. */
    public static final Selection CUSTOM = new Selection("", "", "");

    /** The picked icon pack, or null for Discord's. */
    public synchronized Selection iconSelection() { return selection(ICONS); }

    /** Picks an icon pack ({@code pack} null for Discord's). */
    public synchronized void selectIconPack(String pack, String group, String id) throws Exception {
        if (pack == null) state.remove(ICONS);
        else state.put(ICONS, sourceJson(pack, group, id));
        save();
    }

    /** The picked emoji pack, or null for Discord's. */
    public synchronized Selection emojiSelection() { return selection(EMOJI); }

    /** Picks an emoji pack ({@code pack} null for Discord's). */
    public synchronized void selectEmojiPack(String pack, String group, String id) throws Exception {
        if (pack == null) state.remove(EMOJI);
        else state.put(EMOJI, sourceJson(pack, group, id));
        save();
    }

    /** The picked emoji pack, or null. */
    public synchronized ThemePackage.EmojiPack emojiPack() {
        Selection selection = selection(EMOJI);
        if (selection == null) return null;
        try {
            return repository.get(selection.pack).emojiPack(selection.group, selection.id);
        } catch (Exception e) {
            diagnostics.error("emoji pack " + selection.pack + "/" + selection.group + "/" + selection.id, e);
            return null;
        }
    }

    /** A key that changes when the picked emoji pack does, for its drawn-emoji cache. */
    public synchronized String emojiKey() {
        Selection selection = selection(EMOJI);
        return selection == null ? "none" : (selection.pack + "_" + selection.group + "_" + selection.id).replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** The picked icon pack's icons, or null. */
    public synchronized Map<String, File> iconPack() {
        Selection selection = selection(ICONS);
        if (selection == null) return null;
        try {
            return repository.get(selection.pack).iconPack(selection.group, selection.id);
        } catch (Exception e) {
            diagnostics.error("icon pack " + selection.pack + "/" + selection.group + "/" + selection.id, e);
            return null;
        }
    }

    // ---- fonts: one source per family, like Valenced's FontsSelection ---------------------------------------------

    /** Valenced's roles: Discord's sans fonts (with Noto Sans) and its code fonts (with Source Code Pro). */
    public static String fontRoleOf(String family) {
        if (family.startsWith("ggsans-") || family.startsWith("NotoSans-")) return SANS;
        if (family.startsWith("ggmono-") || family.startsWith("SourceCodePro-")) return MONO;
        return null;
    }

    /** Family to the pack it comes from; families not listed use Discord's. */
    public synchronized Map<String, Selection> fontFamilies() {
        Map<String, Selection> families = new TreeMap<>();
        JSONObject json = fontsJson();
        for (Iterator<String> it = json.keys(); it.hasNext(); ) {
            String family = it.next();
            JSONObject source = json.optJSONObject(family);
            if (source != null) families.put(family, selectionOf(source));
        }
        return families;
    }

    /**
     * Where a role's fonts come from: a pack (every family the pack has for the role, all from it), null for
     * Discord's, or {@link #CUSTOM} when picked font by font. Same rule as Valenced's {@code fontRoleSelectionOf}.
     */
    public synchronized Selection fontRoleSelection(String role) {
        List<Map.Entry<String, Selection>> picked = new ArrayList<>();
        for (Map.Entry<String, Selection> entry : fontFamilies().entrySet()) {
            if (role.equals(fontRoleOf(entry.getKey()))) picked.add(entry);
        }
        if (picked.isEmpty()) return null;
        Selection first = picked.get(0).getValue();
        for (Map.Entry<String, Selection> entry : picked) {
            if (!entry.getValue().is(first.pack, first.group, first.id)) return CUSTOM;
        }
        int offered = 0;
        for (String family : packFamilies(first)) if (role.equals(fontRoleOf(family))) offered++;
        return offered == picked.size() ? first : CUSTOM;
    }

    /** Uses a pack for a role's families, Discord's for the role's others ({@code pack} null: all Discord's). */
    public synchronized void selectFontRole(String role, String pack, String group, String id) throws Exception {
        JSONObject json = fontsJson();
        for (String family : fontFamilies().keySet()) if (role.equals(fontRoleOf(family))) json.remove(family);
        if (pack != null) {
            for (String family : packFamilies(new Selection(pack, group, id))) {
                if (role.equals(fontRoleOf(family))) json.put(family, sourceJson(pack, group, id));
            }
        }
        saveFonts(json);
    }

    /** Picks one family's source ({@code pack} null: Discord's). */
    public synchronized void selectFontFamily(String family, String pack, String group, String id) throws Exception {
        JSONObject json = fontsJson();
        if (pack == null) json.remove(family);
        else json.put(family, sourceJson(pack, group, id));
        saveFonts(json);
    }

    /** The families a pack defines, or none when the pack is gone. */
    public Set<String> packFamilies(Selection source) {
        try {
            return repository.get(source.pack).fontPack(source.group, source.id).keySet();
        } catch (Exception e) {
            return Collections.emptySet();
        }
    }

    /** The picked fonts, every family resolved to its pack's variants, or null for none. */
    public synchronized Map<String, List<ThemePackage.FontVariant>> fontPack() {
        Map<String, List<ThemePackage.FontVariant>> families = new HashMap<>();
        for (Map.Entry<String, Selection> entry : fontFamilies().entrySet()) {
            Selection source = entry.getValue();
            try {
                List<ThemePackage.FontVariant> variants =
                        repository.get(source.pack).fontPack(source.group, source.id).get(entry.getKey());
                if (variants != null) families.put(entry.getKey(), variants);
            } catch (Exception e) {
                diagnostics.error("font " + entry.getKey() + " from " + source.pack, e);
            }
        }
        return families.isEmpty() ? null : families;
    }

    /** A Settings value: the pack's name, "Custom" or "Discord". For fonts the sans role decides, as in Valenced. */
    public synchronized String packName(String kind) {
        Selection selection = FONTS.equals(kind) ? fontRoleSelection(SANS) : selection(kind);
        if (selection == CUSTOM) return "Custom";
        if (selection == null) return "Discord";
        String name = entryName(selection, kind);
        return name == null ? "Discord" : name;
    }

    /** An icon, font or emoji pack's display name, or null when it is gone. */
    public String entryName(Selection selection, String kind) {
        try {
            ThemePackage.Group group = repository.get(selection.pack).groups.get(selection.group);
            Map<String, ThemePackage.Entry> entries = group == null ? null
                    : ICONS.equals(kind) ? group.iconPacks : EMOJI.equals(kind) ? group.emojiPacks : group.fontPacks;
            ThemePackage.Entry entry = entries == null ? null : entries.get(selection.id);
            return entry == null ? null : entry.name;
        } catch (Exception e) {
            return null;
        }
    }

    private JSONObject fontsJson() {
        JSONObject fonts = state.optJSONObject(FONTS);
        JSONObject families = fonts == null ? null : fonts.optJSONObject("families");
        return families == null ? new JSONObject() : families;
    }

    private void saveFonts(JSONObject families) throws Exception {
        if (families.length() == 0) state.remove(FONTS);
        else state.put(FONTS, new JSONObject().put("families", families));
        save();
    }

    private static JSONObject sourceJson(String pack, String group, String id) throws JSONException {
        return new JSONObject().put("package", pack).put("group", group).put("id", id);
    }

    private static Selection selectionOf(JSONObject json) {
        return new Selection(json.optString("package"), json.optString("group"), json.optString("id"));
    }

    /** Drops selections that point into a removed package. */
    public synchronized void forget(String pack) throws Exception {
        for (String kind : new String[] {"colors", ICONS, EMOJI}) {
            Selection selection = selection(kind);
            if (selection != null && selection.pack.equals(pack)) state.remove(kind);
        }
        JSONObject fonts = fontsJson();
        for (Map.Entry<String, Selection> entry : fontFamilies().entrySet()) {
            if (entry.getValue().pack.equals(pack)) fonts.remove(entry.getKey());
        }
        saveFonts(fonts);
        activate();
    }

    private Selection selection(String kind) {
        JSONObject json = state.optJSONObject(kind);
        return json == null ? null : selectionOf(json);
    }

    private void save() throws Exception {
        state.put("format", 1);
        Files.write(stateFile, state.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    /** Reads the selected theme and compiles it for the current base; other bases are compiled when a batch needs them. */
    private void activate() {
        definition = null;
        themeDirectory = null;
        artwork = null;
        compiled = new CompiledTheme[Stock.BASES.length];
        Selection selection = selection("colors");
        if (selection != null) {
            try {
                ThemePackage pack = repository.get(selection.pack);
                definition = pack.theme(selection.group, selection.id);
                themeDirectory = pack.directory;
                artwork = art(pack, definition.background);
            } catch (Exception e) {
                diagnostics.error("theme " + selection.pack + "/" + selection.group + "/" + selection.id + " failed", e);
                definition = null;
                artwork = null;
            }
        }
        apply();
    }

    private void apply() {
        CompiledTheme theme = compiledFor(base);
        recolour.setTheme(theme);
        surfaces.setTheme(theme);
        surfaceRules.select(theme, definition, themeDirectory, artwork);
    }

    /** The selected theme for a base, compiled the first time it is asked for. */
    private CompiledTheme compiledFor(int index) {
        if (definition == null) return CompiledTheme.NONE;
        if (compiled[index] == null) {
            try {
                Bitmap wallpaper = definition.background != null && definition.background.scoped() ? null : artwork;
                compiled[index] = ThemeCompiler.compile(definition, Stock.BASES[index], wallpaper);
            } catch (Exception e) {
                diagnostics.error("theme failed for base " + Stock.BASES[index], e);
                compiled[index] = CompiledTheme.NONE;
            }
        }
        return compiled[index];
    }



    /** Decodes the background, scaled down to about the screen size. */
    private Bitmap art(ThemePackage pack, ThemeDefinition.Background background) {
        if (background == null) return null;
        String source = background.source;
        byte[] bytes;
        try {
            if (source.startsWith("data:")) {
                int comma = source.indexOf(',');
                bytes = Base64.decode(source.substring(comma + 1), Base64.DEFAULT);
            } else if (source.startsWith("http")) {
                File cached = ThemeRepository.cachedBackground(pack.directory, source);
                if (!cached.isFile()) return null;
                bytes = Files.readBytes(cached);
            } else {
                bytes = Files.readBytes(new File(source));
            }
        } catch (Exception e) {
            diagnostics.error("background unreadable", e);
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        int longest = Math.max(screen.widthPixels, screen.heightPixels);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= longest) options.inSampleSize *= 2;
        return Decorate.blur(BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options), background.blur);
    }
}
