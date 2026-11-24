package app.sabicord.packs;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.sabicord.Diagnostics;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Applies an icon pack. Packs name icons the way Valenced does, by Discord's asset name ({@code BellIcon}). Phoenix
 * draws the same drawables as Discord's React Native app: {@code assets/phoenix_fat_client_aliases.txt} maps its
 * {@code res://ic_mana_bell} to the drawable {@code design_components_icon_native_redesign_generated_images_bellicon},
 * which is the asset's folder path plus its lowercased name. So each pack name becomes drawable names, then resource
 * ids, and every drawable load with one of those ids gets the pack's image instead.
 *
 * All of the host's icon paths ({@code Context.getDrawable}, {@code ImageView.setImageResource}, its bitmap cache) end
 * in {@link Resources#getDrawableForDensity}, a framework method. The replacement keeps the original's intrinsic size,
 * so it scales like the stock icon, and stays a plain bitmap drawable, so Discord's tint still colours it.
 */
public final class IconOverrides {
    private static final String ALIASES = "phoenix_fat_client_aliases.txt";
    /** Folders Discord's icons live in, most specific first. */
    private static final String[] SUFFIX_MARKERS = {"_images_", "_icons_"};
    private static final String[] ICON_FOLDERS = {"design_components_icon_native_redesign_generated_images_", "images_native_icons_"};

    private final Map<String, File> icons;
    private final String packageName;
    private final Diagnostics diagnostics;
    /** The pack's image by the real drawable name, built once from names alone (no resource lookups). */
    private volatile Map<String, File> byName;
    /** Resource ids already decided, so a drawable's name is looked up once. */
    private final Map<Integer, File> hits = new ConcurrentHashMap<>();
    private final Set<Integer> misses = ConcurrentHashMap.newKeySet();
    private final Map<File, Bitmap> bitmaps = new ConcurrentHashMap<>();
    /** Resources without the alias table (the system's, other packages'), so they are not read again. */
    private final Map<Resources, Boolean> foreign = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public IconOverrides(Map<String, File> icons, String packageName, Diagnostics diagnostics) {
        this.icons = icons;
        this.packageName = packageName;
        this.diagnostics = diagnostics;
    }

    public void install() {
        XposedHelpers.findAndHookMethod(Resources.class, "getDrawableForDensity", int.class, int.class,
                Resources.Theme.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam call) {
                        try {
                            Resources resources = (Resources) call.thisObject;
                            File file = fileFor(resources, (Integer) call.args[0]);
                            Drawable original = (Drawable) call.getResult();
                            if (file == null || original == null) return;
                            Bitmap bitmap = bitmap(file);
                            if (bitmap != null) call.setResult(new IconDrawable(resources, bitmap, original));
                        } catch (Throwable error) {
                            diagnostics.error("icon", error);
                        }
                    }
                });
    }

    /**
     * The pack's image for a resource id, or null. A drawable is matched by its resource name, so only drawables that
     * are actually loaded cost anything: resolving every icon of the pack up front by name took longer than the rest
     * of Discord's launch.
     */
    private File fileFor(Resources resources, int id) {
        File hit = hits.get(id);
        if (hit != null) return hit;
        if (misses.contains(id)) return null;
        Map<String, File> names = names(resources);
        File file = null;
        if (!names.isEmpty()) {
            try {
                file = names.get(resources.getResourceEntryName(id));
            } catch (Resources.NotFoundException notOurs) {
                // A resource without a name is not an icon of Discord's.
            }
        }
        if (file != null) hits.put(id, file);
        else misses.add(id);
        return file;
    }

    /** Drawable names to pack images, built once from the app's alias table. */
    private Map<String, File> names(Resources resources) {
        Map<String, File> map = byName;
        if (map != null) return map;
        if (resources == Resources.getSystem() || foreign.containsKey(resources)) return java.util.Collections.emptyMap();
        synchronized (this) {
            if (byName != null) return byName;
            // Drawables by what follows an "_images_" or "_icons_" in their name: a pack name matches when it is that
            // whole remainder, so it is one lookup, not a scan of every drawable per icon.
            Map<String, List<String>> bySuffix = new HashMap<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(resources.getAssets().open(ALIASES),
                    StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    String[] fields = line.trim().split(" ");
                    if (fields.length != 3 || !fields[0].equals("drawable")) continue;
                    for (String marker : SUFFIX_MARKERS) {
                        for (int at = fields[2].indexOf(marker); at >= 0; at = fields[2].indexOf(marker, at + 1)) {
                            bySuffix.computeIfAbsent(fields[2].substring(at + marker.length()), k -> new ArrayList<>()).add(fields[2]);
                        }
                    }
                }
            } catch (Exception notTheAppsResources) {
                foreign.put(resources, true);
                return java.util.Collections.emptyMap();
            }
            Map<String, File> resolved = new HashMap<>();
            for (Map.Entry<String, File> icon : icons.entrySet()) {
                String name = icon.getKey().toLowerCase(Locale.ROOT).replace('-', '_');
                for (String folder : ICON_FOLDERS) resolved.put(folder + name, icon.getValue());
                List<String> found = bySuffix.get(name);
                if (found != null) for (String drawable : found) resolved.put(drawable, icon.getValue());
            }
            diagnostics.info("icon pack: " + icons.size() + " icons, " + resolved.size() + " drawable names");
            byName = resolved;
            return resolved;
        }
    }

    private Bitmap bitmap(File file) {
        Bitmap bitmap = bitmaps.get(file);
        if (bitmap != null) return bitmap;
        bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bitmap != null) bitmaps.put(file, bitmap);
        return bitmap;
    }

    /** The pack's image at the size of the icon it replaces. */
    private static final class IconDrawable extends BitmapDrawable {
        private final int width;
        private final int height;

        IconDrawable(Resources resources, Bitmap bitmap, Drawable original) {
            super(resources, bitmap);
            width = original.getIntrinsicWidth();
            height = original.getIntrinsicHeight();
        }

        @Override
        public int getIntrinsicWidth() { return width > 0 ? width : super.getIntrinsicWidth(); }

        @Override
        public int getIntrinsicHeight() { return height > 0 ? height : super.getIntrinsicHeight(); }
    }
}
