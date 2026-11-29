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
    /** Packages that plugins registered this launch (see PluginRuntime); they win over installed ones with their id. */
    private volatile java.util.function.Supplier<List<ThemePackage>> pluginPackages = java.util.Collections::emptyList;

    public ThemeRepository(File root) { packages = new File(root, "packages"); }

    public void setPluginPackages(java.util.function.Supplier<List<ThemePackage>> source) { pluginPackages = source; }

    public synchronized List<ThemePackage> list(List<String> errors) {
        List<ThemePackage> list = new ArrayList<>(pluginPackages.get());
        File[] directories = packages.listFiles(File::isDirectory);
        if (directories == null) return list;
        for (File directory : directories) {
            if (directory.getName().startsWith(".") || fromPlugin(directory.getName()) != null) continue;
            try {
                list.add(load(directory));
            } catch (Exception e) {
                errors.add(directory.getName() + ": " + e.getMessage());
            }
        }
        list.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return list;
    }

    public synchronized ThemePackage get(String id) throws Exception {
        ThemePackage plugin = fromPlugin(id);
        if (plugin != null) return plugin;
        File directory = new File(packages, id);
        if (!Files.isPackageId(id) || !directory.isDirectory()) throw new IOException("no package " + id);
        return load(directory);
    }

    public synchronized void remove(String id) {
        if (Files.isPackageId(id)) Files.deleteTree(new File(packages, id));
    }

    /** Installs {@code data} (ZIP or JSON) and returns the package. Call off the main thread. */
    public ThemePackage install(byte[] data) throws Exception {
        return install(data, null, null, null);
    }

    public boolean update(byte[] data, String id, String current, String version) throws Exception {
        return install(data, id, current, version) != null;
    }

    private ThemePackage install(byte[] data, String id, String current, String version) throws Exception {
        java.nio.file.Files.createDirectories(packages.toPath());
        File staging = java.nio.file.Files.createTempDirectory(packages.toPath(), ".staging-").toFile();
        try {
            File content = Files.isZip(data) ? Files.unzip(data, staging) : stageJson(data, staging);
            ThemePackage staged = load(content);
            if (id != null) {
                if (!id.equals(staged.id) || staged.fromPlugin || (!staged.version.isEmpty() && !version.equals(staged.version))) {
                    throw new IOException("theme manifest does not match the catalog");
                }
                if (staged.version.isEmpty()) {
                    File file = new File(content, "manifest.json");
                    JSONObject manifest = new JSONObject(Files.readText(file)).put("version", version);
                    java.nio.file.Files.write(file.toPath(), manifest.toString(2).getBytes(StandardCharsets.UTF_8));
                }
            }
            downloadBackgrounds(staged);
            synchronized (this) {
                File target = new File(packages, staged.id);
                if (id != null && (!target.isDirectory() || !current.equals(load(target).version))) return null;
                File previous = new File(packages, staging.getName() + ".previous");
                return Files.replaceDirectory(content, target, previous, () -> load(target));
            }
        } finally {
            Files.deleteTree(staging);
        }
    }

    private ThemePackage fromPlugin(String id) {
        for (ThemePackage pack : pluginPackages.get()) if (pack.id.equals(id)) return pack;
        return null;
    }

    private static ThemePackage load(File directory) throws Exception {
        return ThemePackage.read(new JSONObject(Files.readText(new File(directory, "manifest.json"))), directory);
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
