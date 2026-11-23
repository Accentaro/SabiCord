package app.sabicord.themes;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.util.DisplayMetrics;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;

import app.sabicord.Diagnostics;
import app.sabicord.theme.CompiledTheme;
import app.sabicord.theme.Recolour;
import app.sabicord.theme.Stock;
import app.sabicord.theme.Surfaces;
import app.sabicord.theme.ThemeCompiler;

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

        Selection(String pack, String group, String id) {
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
    private final Diagnostics diagnostics;
    private JSONObject state = new JSONObject();
    /** The selected theme compiled for each base ({@link Stock#BASES} order). */
    private CompiledTheme[] compiled = none();
    /** The base the guest paints with, from {@link app.sabicord.theme.BaseDetector}; Ash until a batch shows otherwise. */
    private volatile int base = Stock.baseIndex("dark");

    public Themes(File root, Recolour recolour, Surfaces surfaces, Diagnostics diagnostics) {
        this.repository = new ThemeRepository(root);
        this.stateFile = new File(root, "state.json");
        this.recolour = recolour;
        this.surfaces = surfaces;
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

    /** Drops selections that point into a removed package. */
    public synchronized void forget(String pack) throws Exception {
        for (String kind : new String[] {"colors", "icons", "fonts"}) {
            Selection selection = selection(kind);
            if (selection != null && selection.pack.equals(pack)) state.remove(kind);
        }
        save();
        activate();
    }

    private Selection selection(String kind) {
        JSONObject json = state.optJSONObject(kind);
        if (json == null) return null;
        return new Selection(json.optString("package"), json.optString("group"), json.optString("id"));
    }

    private void save() throws Exception {
        state.put("format", 1);
        Files.write(stateFile, state.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    /** Compiles the selected theme for every base, so a base switch needs no work on the op thread. */
    private void activate() {
        CompiledTheme[] next = none();
        Selection selection = selection("colors");
        if (selection != null) {
            try {
                ThemePackage pack = repository.get(selection.pack);
                ThemeDefinition theme = pack.theme(selection.group, selection.id);
                Bitmap art = art(pack, theme.background);
                for (int i = 0; i < next.length; i++) next[i] = ThemeCompiler.compile(theme, Stock.BASES[i], art);
            } catch (Exception e) {
                diagnostics.error("theme " + selection.pack + "/" + selection.group + "/" + selection.id + " failed", e);
                next = none();
            }
        }
        compiled = next;
        apply();
    }

    private void apply() {
        recolour.setTheme(compiled[base]);
        surfaces.setTheme(compiled[base]);
    }

    private static CompiledTheme[] none() {
        CompiledTheme[] themes = new CompiledTheme[Stock.BASES.length];
        java.util.Arrays.fill(themes, CompiledTheme.NONE);
        return themes;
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
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }
}
