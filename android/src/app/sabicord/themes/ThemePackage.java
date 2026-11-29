package app.sabicord.themes;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An installed theme package: a directory with a {@code manifest.json} that registers groups of colour themes, icon
 * packs and font packs, the same shape as Valenced's {@code registerGroup}/{@code registerTheme}/
 * {@code registerIconPack}/{@code registerFontPack} calls (see api/themes.d.ts, {@code ThemePackageManifest}).
 */
public final class ThemePackage {
    public static final int FORMAT = 1;
    static final java.util.regex.Pattern PACKAGE_ID = java.util.regex.Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,99}");

    /** An entry in a group: a colour theme, an icon pack or a font pack. */
    public static final class Entry {
        public final String id;
        public final String name;
        public final String description;
        /** For themes: a path relative to the package, or the theme itself. Packs keep their whole definition. */
        final Object source;

        Entry(String id, String name, String description, Object source) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.source = source;
        }
    }

    public static final class Group {
        public final String id;
        public final String name;
        public final String description;
        public final Map<String, Entry> themes;
        public final Map<String, Entry> iconPacks;
        public final Map<String, Entry> fontPacks;
        public final Map<String, Entry> emojiPacks;

        Group(String id, String name, String description, Map<String, Entry> themes, Map<String, Entry> iconPacks,
              Map<String, Entry> fontPacks, Map<String, Entry> emojiPacks) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.themes = Collections.unmodifiableMap(themes);
            this.iconPacks = Collections.unmodifiableMap(iconPacks);
            this.fontPacks = Collections.unmodifiableMap(fontPacks);
            this.emojiPacks = Collections.unmodifiableMap(emojiPacks);
        }
    }

    public final String id;
    public final String name;
    public final String description;
    public final String version;
    public final List<String> authors;
    public final Map<String, Group> groups;
    public final File directory;
    /** Registered by an installed plugin this launch, not installed as a package. */
    public final boolean fromPlugin;

    private ThemePackage(String id, String name, String description, String version, List<String> authors,
                         Map<String, Group> groups, File directory, boolean fromPlugin) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.version = version;
        this.authors = authors;
        this.groups = Collections.unmodifiableMap(groups);
        this.directory = directory;
        this.fromPlugin = fromPlugin;
    }

    public static ThemePackage read(JSONObject manifest, File directory) throws JSONException {
        if (manifest.optInt("format", 0) != FORMAT) throw new JSONException("unsupported package format");
        String id = manifest.getString("id");
        if (!PACKAGE_ID.matcher(id).matches()) throw new JSONException("bad package id: " + id);
        JSONObject groupsJson = manifest.optJSONObject("groups");
        if (groupsJson == null) throw new JSONException("package has no groups");
        Map<String, Group> groups = new LinkedHashMap<>();
        for (Iterator<String> it = groupsJson.keys(); it.hasNext(); ) {
            String groupId = it.next();
            JSONObject group = groupsJson.getJSONObject(groupId);
            groups.put(groupId, new Group(groupId, group.optString("name", groupId), group.optString("description", ""),
                    themes(group.optJSONObject("themes"), directory), packs(group.optJSONObject("iconPacks")),
                    packs(group.optJSONObject("fontPacks")), packs(group.optJSONObject("emojiPacks"))));
        }
        return new ThemePackage(id, manifest.optString("name", id), manifest.optString("description", ""),
                manifest.optString("version", ""), ThemeDefinition.authors(manifest.opt("authors")), groups, directory,
                manifest.optJSONObject("source") != null && "plugin".equals(manifest.optJSONObject("source").optString("kind")));
    }

    /** Loads a colour theme of this package, with a relative background path made absolute. */
    public ThemeDefinition theme(String groupId, String themeId) throws Exception {
        Group group = groups.get(groupId);
        Entry entry = group == null ? null : group.themes.get(themeId);
        if (entry == null) throw new JSONException("no theme " + groupId + "/" + themeId + " in " + id);
        ThemeDefinition theme = ThemeFormats.parse(themeJson(entry.source, directory));
        ThemeDefinition.Background background = theme.background;
        if (background != null && !background.source.contains(":")) {
            File file = resolve(directory, background.source);
            theme = theme.withBackground(background.withSource(file.getAbsolutePath()));
        }
        return theme;
    }

    /** One file of a font family, as in Valenced's {@code FontVariant}. */
    public static final class FontVariant {
        /** The file, or null for {@code 'system-ui'} (the device's UI font). */
        public final File file;
        public final int weight;
        public final boolean italic;
        /** Variable font axes as {@code 'wght' 600, 'slnt' -10}, or null. */
        public final String axes;

        public boolean isSystem() { return file == null; }

        FontVariant(File file, int weight, boolean italic, String axes) {
            this.file = file;
            this.weight = weight;
            this.italic = italic;
            this.axes = axes;
        }
    }

    /** An icon pack's icons: Discord asset name (such as {@code BellIcon}) to image file. */
    public Map<String, File> iconPack(String groupId, String packId) throws JSONException {
        JSONObject icons = pack(groupId, packId, true).optJSONObject("icons");
        Map<String, File> files = new LinkedHashMap<>();
        if (icons == null) return files;
        for (Iterator<String> it = icons.keys(); it.hasNext(); ) {
            String name = it.next();
            files.put(name, resolve(directory, icons.getString(name)));
        }
        return files;
    }

    /**
     * A font pack's families: name Discord asks for (such as {@code ggsans-Normal}) to its variants. A family set to
     * {@code 'system-ui'}, or a variant whose path is {@code 'system-ui'}, means the device's UI font.
     */
    public Map<String, List<FontVariant>> fontPack(String groupId, String packId) throws JSONException {
        JSONObject families = pack(groupId, packId, false).optJSONObject("families");
        Map<String, List<FontVariant>> result = new LinkedHashMap<>();
        if (families == null) return result;
        for (Iterator<String> it = families.keys(); it.hasNext(); ) {
            String family = it.next();
            List<FontVariant> list = new java.util.ArrayList<>();
            if (SYSTEM_UI.equals(families.opt(family))) list.add(new FontVariant(null, 400, false, null));
            org.json.JSONArray variants = families.optJSONArray(family);
            for (int i = 0; variants != null && i < variants.length(); i++) {
                JSONObject variant = variants.getJSONObject(i);
                String path = variant.getString("path");
                list.add(new FontVariant(SYSTEM_UI.equals(path) ? null : resolve(directory, path), variant.optInt("weight", 400),
                        variant.optBoolean("italic", false), axes(variant.optJSONObject("axes"))));
            }
            if (!list.isEmpty()) result.put(family, list);
        }
        return result;
    }

    /** An emoji pack, as in Valenced: a folder of {@code emoji-<codepoints>.png} images and/or a font. */
    public static final class EmojiPack {
        /** The images folder, or null. */
        public final File images;
        /** A font file, {@code "system"} for the device's emoji font, or null. */
        public final String font;

        EmojiPack(File images, String font) {
            this.images = images;
            this.font = font;
        }
    }

    public EmojiPack emojiPack(String groupId, String packId) throws JSONException {
        Group group = groups.get(groupId);
        Entry entry = group == null ? null : group.emojiPacks.get(packId);
        if (entry == null) throw new JSONException("no emoji pack " + groupId + "/" + packId + " in " + id);
        JSONObject pack = (JSONObject) entry.source;
        String images = pack.optString("images", "");
        String font = pack.optString("font", "");
        return new EmojiPack(images.isEmpty() ? null : resolve(directory, images),
                font.isEmpty() ? null : "system".equals(font) ? "system" : resolve(directory, font).getAbsolutePath());
    }

    /** Valenced's marker for the device's UI font. */
    public static final String SYSTEM_UI = "system-ui";

    private JSONObject pack(String groupId, String packId, boolean icons) throws JSONException {
        Group group = groups.get(groupId);
        Entry entry = group == null ? null : (icons ? group.iconPacks : group.fontPacks).get(packId);
        if (entry == null) throw new JSONException("no " + (icons ? "icon" : "font") + " pack " + groupId + "/" + packId + " in " + id);
        return (JSONObject) entry.source;
    }

    /** Valenced's rule: four-character tags with finite values. */
    private static String axes(JSONObject json) {
        if (json == null) return null;
        StringBuilder out = new StringBuilder();
        for (Iterator<String> it = json.keys(); it.hasNext(); ) {
            String tag = it.next();
            double value = json.optDouble(tag);
            if (tag.length() != 4 || tag.contains("'") || Double.isNaN(value) || Double.isInfinite(value)) continue;
            if (out.length() > 0) out.append(", ");
            out.append('\'').append(tag).append("' ").append(value);
        }
        return out.length() == 0 ? null : out.toString();
    }

    private static Map<String, Entry> themes(JSONObject json, File directory) throws JSONException {
        Map<String, Entry> themes = new LinkedHashMap<>();
        if (json == null) return themes;
        for (Iterator<String> it = json.keys(); it.hasNext(); ) {
            String themeId = it.next();
            Object source = json.get(themeId);
            JSONObject theme;
            try {
                theme = themeJson(source, directory);
            } catch (Exception e) {
                throw new JSONException("theme " + themeId + ": " + e.getMessage());
            }
            ThemeDefinition definition = ThemeFormats.parse(theme);
            themes.put(themeId, new Entry(themeId, definition.name, definition.description, source));
        }
        return themes;
    }

    private static Map<String, Entry> packs(JSONObject json) throws JSONException {
        Map<String, Entry> packs = new LinkedHashMap<>();
        if (json == null) return packs;
        for (Iterator<String> it = json.keys(); it.hasNext(); ) {
            String packId = it.next();
            JSONObject pack = json.getJSONObject(packId);
            packs.put(packId, new Entry(packId, pack.optString("name", packId), pack.optString("description", ""), pack));
        }
        return packs;
    }

    private static JSONObject themeJson(Object source, File directory) throws Exception {
        if (source instanceof JSONObject) return (JSONObject) source;
        if (!(source instanceof String)) throw new JSONException("theme must be a path or an object");
        return new JSONObject(Files.readText(resolve(directory, (String) source)));
    }

    /** A path inside the package; anything that escapes it is refused. */
    public static File resolve(File directory, String relative) throws JSONException {
        File file = new File(directory, relative);
        try {
            String root = directory.getCanonicalPath() + File.separator;
            if (!file.getCanonicalPath().startsWith(root)) throw new JSONException("path escapes package: " + relative);
        } catch (java.io.IOException e) {
            throw new JSONException("bad path: " + relative);
        }
        return file;
    }
}
