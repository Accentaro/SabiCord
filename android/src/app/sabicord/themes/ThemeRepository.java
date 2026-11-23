package app.sabicord.themes;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installed theme packages under {@code files/sabicord/themes/packages/<id>/}. Imports accept a package ZIP, a
 * package manifest with inline themes, or a single theme JSON in any format {@link ThemeFormats} reads (wrapped into
 * a one-theme package). Web backgrounds are downloaded at import time, so loading a theme never needs the network.
 */
public final class ThemeRepository {
    private final File packages;

    public ThemeRepository(File root) { packages = new File(root, "packages"); }

    public List<ThemePackage> list(List<String> errors) {
        List<ThemePackage> list = new ArrayList<>();
        File[] directories = packages.listFiles(File::isDirectory);
        if (directories == null) return list;
        for (File directory : directories) {
            if (directory.getName().startsWith(".")) continue;
            try {
                list.add(load(directory));
            } catch (Exception e) {
                errors.add(directory.getName() + ": " + e.getMessage());
            }
        }
        list.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return list;
    }

    public ThemePackage get(String id) throws Exception {
        File directory = new File(packages, id);
        if (!id.matches("[a-zA-Z0-9._-]{1,100}") || !directory.isDirectory()) throw new IOException("no package " + id);
        return load(directory);
    }

    public void remove(String id) {
        if (id.matches("[a-zA-Z0-9._-]{1,100}")) Files.deleteTree(new File(packages, id));
    }

    /** Installs {@code data} (ZIP or JSON) and returns the package. Call off the main thread. */
    public ThemePackage install(byte[] data) throws Exception {
        File staging = new File(packages, ".staging");
        Files.deleteTree(staging);
        if (!staging.mkdirs()) throw new IOException("cannot create " + staging);
        try {
            File content = isZip(data) ? unzip(data, staging) : stageJson(data, staging);
            JSONObject manifest = new JSONObject(Files.readText(new File(content, "manifest.json")));
            if (!manifest.has("groups") && manifest.has("dist")) {
                // Valenced plugins are JavaScript; Phoenix has no JS engine yet, so they are converted on a computer.
                throw new IOException(manifest.optString("name", "This") + " is a Valenced plugin. Convert it into a "
                        + "Sabicord theme package with tools/theme-pack.mjs, then import the package.");
            }
            ThemePackage staged = load(content);
            downloadBackgrounds(staged);
            File target = new File(packages, staged.id);
            Files.deleteTree(target);
            if (!content.renameTo(target)) throw new IOException("cannot install " + staged.id);
            return load(target);
        } finally {
            Files.deleteTree(staging);
        }
    }

    private static ThemePackage load(File directory) throws Exception {
        return ThemePackage.read(new JSONObject(Files.readText(new File(directory, "manifest.json"))), directory);
    }

    private static boolean isZip(byte[] data) {
        return data.length > 4 && data[0] == 'P' && data[1] == 'K' && data[2] == 3 && data[3] == 4;
    }

    /** Extracts a package ZIP. The manifest may sit at the root or inside one top-level folder. */
    private static File unzip(byte[] data, File staging) throws Exception {
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.isDirectory()) continue;
                File file = ThemePackage.resolve(staging, entry.getName());
                byte[] bytes = Files.read(zip);
                total += bytes.length;
                if (total > Files.MAX_BYTES) throw new IOException("package is larger than " + (Files.MAX_BYTES >> 20) + " MB");
                Files.write(file, bytes);
            }
        }
        if (new File(staging, "manifest.json").isFile()) return staging;
        File[] children = staging.listFiles();
        if (children != null && children.length == 1 && new File(children[0], "manifest.json").isFile()) return children[0];
        throw new IOException("the ZIP has no manifest.json");
    }

    /** A package manifest is staged as-is; a single theme is wrapped into a one-theme package. */
    private static File stageJson(byte[] data, File staging) throws Exception {
        JSONObject json;
        try {
            json = new JSONObject(new String(data, StandardCharsets.UTF_8).trim());
        } catch (JSONException e) {
            throw new IOException("not a theme: the file is neither a ZIP nor JSON");
        }
        if (json.has("groups")) {
            Files.write(new File(staging, "manifest.json"), data);
            return staging;
        }
        ThemeDefinition theme = ThemeFormats.parse(json);
        // Named after the theme, so importing a newer copy replaces the old one.
        String id = "imported." + slug(theme.name);
        JSONObject group = new JSONObject()
                .put("name", theme.name)
                .put("themes", new JSONObject().put("theme", "theme.json"));
        JSONObject manifest = new JSONObject()
                .put("format", ThemePackage.FORMAT)
                .put("id", id)
                .put("name", theme.name)
                .put("description", theme.description)
                .put("authors", new JSONArray(theme.authors))
                .put("groups", new JSONObject().put("themes", group));
        Files.write(new File(staging, "manifest.json"), manifest.toString(2).getBytes(StandardCharsets.UTF_8));
        Files.write(new File(staging, "theme.json"), theme.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
        return staging;
    }

    private static void downloadBackgrounds(ThemePackage pack) throws Exception {
        for (ThemePackage.Group group : pack.groups.values()) {
            for (ThemePackage.Entry entry : group.themes.values()) {
                ThemeDefinition.Background background = pack.theme(group.id, entry.id).background;
                if (background == null || !background.source.startsWith("http")) continue;
                File cached = cachedBackground(pack.directory, background.source);
                if (!cached.isFile()) Files.write(cached, Files.download(background.source));
            }
        }
    }

    /** Where a web background of a package is kept. */
    public static File cachedBackground(File packageDirectory, String url) {
        return new File(packageDirectory, ".backgrounds/" + shortHash(url.getBytes(StandardCharsets.UTF_8)));
    }

    private static String slug(String name) {
        String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (slug.length() > 40) slug = slug.substring(0, 40);
        return slug.isEmpty() ? "theme" : slug;
    }

    private static String shortHash(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) hex.append(String.format("%02x", digest[i]));
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(java.util.Arrays.hashCode(data));
        }
    }
}
