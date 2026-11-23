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
    private static final String[] ICON_FOLDERS = {"design_components_icon_native_redesign_generated_images_", "images_native_icons_"};

    private final Map<String, File> icons;
    private final String packageName;
    private final Diagnostics diagnostics;
    private volatile Map<Integer, File> byId;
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
                            File file = ids(resources).get((Integer) call.args[0]);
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

    /** Resource id to pack image, built once from the app's own resources. */
    private Map<Integer, File> ids(Resources resources) {
        Map<Integer, File> map = byId;
        if (map != null) return map;
        if (resources == Resources.getSystem() || foreign.containsKey(resources)) return java.util.Collections.emptyMap();
        synchronized (this) {
            if (byId != null) return byId;
            List<String> drawables = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(resources.getAssets().open(ALIASES),
                    StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    String[] fields = line.trim().split(" ");
                    if (fields.length == 3 && fields[0].equals("drawable")) drawables.add(fields[2]);
                }
            } catch (Exception notTheAppsResources) {
                foreign.put(resources, true);
                return java.util.Collections.emptyMap();
            }
            Map<Integer, File> resolved = new HashMap<>();
            int matched = 0;
            for (Map.Entry<String, File> icon : icons.entrySet()) {
                boolean found = false;
                for (String drawable : candidates(icon.getKey(), drawables)) {
                    int id = resources.getIdentifier(drawable, "drawable", packageName);
                    if (id == 0) continue;
                    resolved.put(id, icon.getValue());
                    found = true;
                }
                if (found) matched++;
            }
            diagnostics.info("icon pack: " + matched + " of " + icons.size() + " icons matched, " + resolved.size() + " drawables");
            byId = resolved;
            return resolved;
        }
    }

    /**
     * Drawable names for a pack name: the name lowercased with {@code -} as {@code _} (React Native's rule), in the
     * icon folders, and in any {@code images}/{@code icons} folder the alias table lists. A plain suffix match would
     * hit unrelated art ({@code ..._img_boost_} + a short name), so the match must start at a folder.
     */
    private static List<String> candidates(String asset, List<String> drawables) {
        String name = asset.toLowerCase(Locale.ROOT).replace('-', '_');
        List<String> names = new ArrayList<>();
        for (String folder : ICON_FOLDERS) names.add(folder + name);
        for (String drawable : drawables) {
            if ((drawable.endsWith("_images_" + name) || drawable.endsWith("_icons_" + name)) && !names.contains(drawable)) {
                names.add(drawable);
            }
        }
        return names;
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
