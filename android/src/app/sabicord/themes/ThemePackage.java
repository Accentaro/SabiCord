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

        Group(String id, String name, String description, Map<String, Entry> themes, Map<String, Entry> iconPacks,
              Map<String, Entry> fontPacks) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.themes = Collections.unmodifiableMap(themes);
            this.iconPacks = Collections.unmodifiableMap(iconPacks);
            this.fontPacks = Collections.unmodifiableMap(fontPacks);
        }
    }

    public final String id;
    public final String name;
    public final String description;
    public final String version;
    public final List<String> authors;
    public final Map<String, Group> groups;
    public final File directory;

    private ThemePackage(String id, String name, String description, String version, List<String> authors,
                         Map<String, Group> groups, File directory) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.version = version;
        this.authors = authors;
        this.groups = Collections.unmodifiableMap(groups);
        this.directory = directory;
    }

    public static ThemePackage read(JSONObject manifest, File directory) throws JSONException {
        if (manifest.optInt("format", 0) != FORMAT) throw new JSONException("unsupported package format");
        String id = manifest.getString("id");
        if (!id.matches("[a-zA-Z0-9._-]{1,100}")) throw new JSONException("bad package id: " + id);
        JSONObject groupsJson = manifest.optJSONObject("groups");
        if (groupsJson == null) throw new JSONException("package has no groups");
        Map<String, Group> groups = new LinkedHashMap<>();
        for (Iterator<String> it = groupsJson.keys(); it.hasNext(); ) {
            String groupId = it.next();
            JSONObject group = groupsJson.getJSONObject(groupId);
            groups.put(groupId, new Group(groupId, group.optString("name", groupId), group.optString("description", ""),
                    themes(group.optJSONObject("themes"), directory), packs(group.optJSONObject("iconPacks")),
                    packs(group.optJSONObject("fontPacks"))));
        }
        return new ThemePackage(id, manifest.optString("name", id), manifest.optString("description", ""),
                manifest.optString("version", ""), ThemeDefinition.authors(manifest.opt("authors")), groups, directory);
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
            theme = theme.withBackground(new ThemeDefinition.Background(file.getAbsolutePath(), background.opacity,
                    background.dimming, background.blur));
        }
        return theme;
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
    static File resolve(File directory, String relative) throws JSONException {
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
