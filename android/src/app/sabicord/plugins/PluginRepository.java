package app.sabicord.plugins;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import app.sabicord.themes.Files;
import app.sabicord.themes.ThemePackage;

/**
 * Installed plugins under {@code files/sabicord/plugins/<id>/}, in Valenced's format: a ZIP with {@code manifest.json}
 * ({@code format}, {@code id}, {@code name}, ..., {@code dist.script}) and the built script, plus its assets. Which
 * plugins are on is kept in {@code state.json}; a newly installed plugin is on.
 */
public final class PluginRepository {
    /** An installed plugin. */
    public static final class Plugin {
        public final String id;
        public final String name;
        public final String description;
        public final String version;
        public final String author;
        public final File directory;
        public final File script;
        public final JSONObject manifest;
        /**
         * Depends on {@code sabicord.api}: written for Sabicord, so its {@code start} runs. Other plugins (Valenced's)
         * only get {@code preInit}, which is where theme, icon, font and emoji packs register.
         */
        public final boolean sabicord;

        Plugin(JSONObject manifest, File directory) throws JSONException {
            this.manifest = manifest;
            this.id = manifest.getString("id");
            this.name = manifest.optString("name", id);
            this.description = manifest.optString("description", "");
            this.version = manifest.optString("version", "");
            this.author = manifest.optString("author", "").replaceAll("\\s*<\\d+>.*$", "");
            this.directory = directory;
            JSONObject dist = manifest.getJSONObject("dist");
            this.script = ThemePackage.resolve(directory, dist.getString("script"));
            JSONObject dependencies = manifest.optJSONObject("dependencies");
            this.sabicord = dependencies != null && dependencies.has("sabicord.api");
        }
    }

    private final File root;
    private final File stateFile;
    private JSONObject state = new JSONObject();

    public PluginRepository(File root) {
        this.root = new File(root, "packages");
        this.stateFile = new File(root, "state.json");
        try {
            if (stateFile.isFile()) state = new JSONObject(Files.readText(stateFile));
        } catch (Exception unreadable) {
            state = new JSONObject();
        }
    }

    /** True when {@code data} is a plugin ZIP (a manifest with {@code dist}), as opposed to a theme package. */
    public static boolean isPlugin(byte[] data) {
        if (!Files.isZip(data)) return false;
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(data))) {
            for (java.util.zip.ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().endsWith("manifest.json") && entry.getName().split("/").length <= 2) {
                    return new JSONObject(new String(Files.read(zip), StandardCharsets.UTF_8)).has("dist");
                }
            }
        } catch (Exception notAPlugin) {
            return false;
        }
        return false;
    }

    public synchronized List<Plugin> list(List<String> errors) {
        List<Plugin> list = new ArrayList<>();
        File[] directories = root.listFiles(File::isDirectory);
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

    /** Installs a plugin ZIP (replacing one with the same id) and turns it on. Call off the main thread. */
    public synchronized Plugin install(byte[] data) throws Exception {
        File staging = new File(root, ".staging");
        Files.deleteTree(staging);
        if (!staging.mkdirs()) throw new IOException("cannot create " + staging);
        try {
            File content = Files.unzip(data, staging);
            Plugin staged = load(content);
            if (!staged.id.matches("[a-zA-Z0-9._-]{1,100}")) throw new IOException("bad plugin id: " + staged.id);
            if (!staged.script.isFile()) throw new IOException("the ZIP has no " + staged.script.getName());
            File target = new File(root, staged.id);
            Files.deleteTree(target);
            if (!content.renameTo(target)) throw new IOException("cannot install " + staged.id);
            setEnabled(staged.id, true);
            return load(target);
        } finally {
            Files.deleteTree(staging);
        }
    }

    public synchronized void remove(String id) throws Exception {
        if (!id.matches("[a-zA-Z0-9._-]{1,100}")) return;
        Files.deleteTree(new File(root, id));
        Files.deleteTree(storageFile(id));
        JSONObject enabled = state.optJSONObject("enabled");
        if (enabled != null) enabled.remove(id);
        save();
    }

    public synchronized boolean isEnabled(String id) {
        JSONObject enabled = state.optJSONObject("enabled");
        return enabled == null || enabled.optBoolean(id, true);
    }

    public synchronized void setEnabled(String id, boolean on) throws Exception {
        JSONObject enabled = state.optJSONObject("enabled");
        if (enabled == null) state.put("enabled", enabled = new JSONObject());
        enabled.put(id, on);
        save();
    }

    /** Where a plugin's storage lives (plugin settings and data; kept apart from its files so updates keep it). */
    public File storageFile(String id) {
        return new File(root.getParentFile(), "storage/" + id + ".json");
    }

    private void save() throws Exception {
        Files.write(stateFile, state.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    private static Plugin load(File directory) throws Exception {
        return new Plugin(new JSONObject(Files.readText(new File(directory, "manifest.json"))), directory);
    }
}
