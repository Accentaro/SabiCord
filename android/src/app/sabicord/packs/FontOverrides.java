package app.sabicord.packs;

import android.content.res.AssetManager;
import android.graphics.Typeface;

import java.io.FileInputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import app.sabicord.Diagnostics;
import app.sabicord.themes.ThemePackage.FontVariant;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Applies a font pack. Phoenix loads every font from {@code assets/fonts/<family>.ttf} (for example
 * {@code ggsans-SemiboldItalic}): as a {@link Typeface} for Android text, and as raw bytes for its Rust layout. Both
 * reads go through framework methods, so both are redirected to the pack's file and text measures and draws with the
 * same font. Families the pack does not define keep Discord's font.
 *
 * {@code 'system-ui'} draws with the device's UI font ({@code Typeface.SANS_SERIF}, so a custom device font applies)
 * and gives the Rust layout the system's sans-serif file ({@link SystemFonts}).
 *
 * Variant choice follows Valenced: a pack lists upright family names, so a missing {@code ...Italic} name falls back
 * to its upright family drawn slanted; then the variant with the same slant and the closest weight wins.
 */
public final class FontOverrides {
    private static final String PREFIX = "fonts/";
    private static final String ITALIC = "Italic";
    /** Weight implied by the style part of Discord's font names. */
    private static final String[][] WEIGHTS = {
            {"ExtraBold", "800"}, {"Semibold", "600"}, {"SemiBold", "600"}, {"Medium", "500"}, {"Bold", "700"},
            {"Black", "900"}, {"Light", "300"}, {"Thin", "100"}, {"Normal", "400"}, {"Regular", "400"},
    };

    /** A resolved request: the variant, the file to read, the weight and slant Discord asked for. */
    private static final class Pick {
        final FontVariant variant;
        final java.io.File file;
        final int weight;
        final boolean italic;
        final boolean slanted;

        Pick(FontVariant variant, java.io.File file, int weight, boolean italic, boolean slanted) {
            this.variant = variant;
            this.file = file;
            this.weight = weight;
            this.italic = italic;
            this.slanted = slanted;
        }
    }

    private static final Pick NONE = new Pick(null, null, 0, false, false);

    private final Map<String, List<FontVariant>> families;
    private final Diagnostics diagnostics;
    private final Map<String, Pick> picks = new ConcurrentHashMap<>();
    private final Map<String, Typeface> typefaces = new ConcurrentHashMap<>();

    public FontOverrides(Map<String, List<FontVariant>> families, Diagnostics diagnostics) {
        this.families = families;
        this.diagnostics = diagnostics;
    }

    public void install() {
        XposedHelpers.findAndHookMethod(AssetManager.class, "open", String.class, int.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam call) {
                try {
                    Pick pick = pick((String) call.args[0]);
                    if (pick != null) call.setResult(new FileInputStream(pick.file));
                } catch (Throwable error) {
                    diagnostics.error("font bytes", error);
                }
            }
        });
        XposedHelpers.findAndHookMethod(Typeface.class, "createFromAsset", AssetManager.class, String.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam call) {
                try {
                    String path = (String) call.args[1];
                    Pick pick = pick(path);
                    if (pick != null) call.setResult(typeface(path, pick));
                } catch (Throwable error) {
                    diagnostics.error("font typeface", error);
                }
            }
        });
    }

    /** The pack's file for an asset path, or null to keep Discord's. */
    private Pick pick(String path) {
        if (path == null || !path.startsWith(PREFIX)) return null;
        Pick cached = picks.get(path);
        if (cached != null) return cached == NONE ? null : cached;
        String name = path.substring(PREFIX.length());
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        boolean italic = name.endsWith(ITALIC);
        String family = name;
        boolean slanted = false;
        if (!families.containsKey(name) && italic && families.containsKey(name.substring(0, name.length() - ITALIC.length()))) {
            family = name.substring(0, name.length() - ITALIC.length());
            slanted = true;
        }
        List<FontVariant> variants = families.get(family);
        Pick pick = NONE;
        if (variants != null) {
            int weight = weightOf(family);
            FontVariant best = closest(variants, weight, italic);
            // 'system-ui' draws with the device font; the layout gets the system file closest to the asked style.
            java.io.File file = best == null ? null : best.isSystem() ? SystemFonts.sansSerif(weight, italic) : best.file;
            if (file != null && file.isFile()) pick = new Pick(best, file, weight, italic, slanted && !best.italic);
        }
        picks.put(path, pick);
        if (pick != NONE) diagnostics.info("font " + path + " -> " + (pick.variant.isSystem() ? "system-ui " : "") + pick.file.getName());
        return pick == NONE ? null : pick;
    }

    private Typeface typeface(String path, Pick pick) {
        Typeface cached = typefaces.get(path);
        if (cached != null) return cached;
        if (pick.variant.isSystem()) {
            Typeface system = Typeface.create(Typeface.SANS_SERIF, pick.weight, pick.italic);
            typefaces.put(path, system);
            return system;
        }
        Typeface.Builder builder = new Typeface.Builder(pick.variant.file);
        if (pick.variant.axes != null) builder.setFontVariationSettings(pick.variant.axes);
        Typeface typeface = builder.build();
        if (pick.slanted) typeface = Typeface.create(typeface, typeface.getWeight(), true);
        typefaces.put(path, typeface);
        return typeface;
    }

    /** Same slant first, then the closest weight, heavier on ties. */
    private static FontVariant closest(List<FontVariant> variants, int weight, boolean italic) {
        FontVariant best = null;
        for (FontVariant variant : variants) {
            if (best == null || better(variant, best, weight, italic)) best = variant;
        }
        return best;
    }

    private static boolean better(FontVariant a, FontVariant b, int weight, boolean italic) {
        int slantA = a.italic == italic ? 0 : 1, slantB = b.italic == italic ? 0 : 1;
        if (slantA != slantB) return slantA < slantB;
        int distanceA = Math.abs(a.weight - weight), distanceB = Math.abs(b.weight - weight);
        if (distanceA != distanceB) return distanceA < distanceB;
        return a.weight > b.weight;
    }

    private static int weightOf(String family) {
        for (String[] entry : WEIGHTS) if (family.endsWith(entry[0])) return Integer.parseInt(entry[1]);
        return 400;
    }
}
