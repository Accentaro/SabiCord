package app.sabicord.plugins;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.sabicord.themes.Files;
import app.sabicord.themes.ThemePackage;

/**
 * Installed plugins under {@code files/sabicord/plugins/<id>/}, in Valenced's format: a ZIP with {@code manifest.json}
 * ({@code format}, {@code id}, {@code name}, ..., {@code dist.script}) and the built script, plus its assets. Which
 * plugins are on is kept in {@code state.json}; a newly installed plugin is on.
 */
public final class PluginRepository {
    /** A plugin's developer or contributor, from a manifest's {@code "Name <discord user id>"}. */
    public static final class Person {
        private static final Pattern ENTRY = Pattern.compile("^(.*?)\\s*<(\\d+)>");

        public final String name;
        /** The Discord user id, or empty. */
        public final String userId;
        public final boolean developer;

        Person(String entry, boolean developer) {
            Matcher match = ENTRY.matcher(entry);
            boolean found = match.find();
            this.name = found ? match.group(1).trim() : entry.trim();
            this.userId = found ? match.group(2) : "";
            this.developer = developer;
        }
    }

    /** An installed plugin. */
    public static final class Plugin {
        public final String id;
        public final String name;
        public final String description;
        public final String version;
        public final String author;
        /** The author, then the contributors. */
        public final List<Person> people = new ArrayList<>();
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
            if (!manifest.optString("author", "").isEmpty()) people.add(new Person(manifest.getString("author"), true));
            JSONArray contributors = manifest.optJSONArray("contributors");
            if (contributors != null) {
                for (int i = 0; i < contributors.length(); i++) {
                    if (!contributors.optString(i, "").isEmpty()) people.add(new Person(contributors.getString(i), false));
                }
            }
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
        return install(data, plugin -> {});
    }

    interface InstallStep {
        void run(Plugin plugin) throws Exception;
    }

    synchronized Plugin install(byte[] data, InstallStep beforeCommit) throws Exception {
        return install(data, null, null, null, beforeCommit);
    }

    public synchronized boolean update(byte[] data, String id, String current, String version, String range) throws Exception {
        Plugin installed = installed(id);
        if (installed == null || !current.equals(installed.version)) return false;
        install(data, id, version, range, plugin -> {});
        return true;
    }

    private Plugin install(byte[] data, String id, String version, String range,
                           InstallStep beforeCommit) throws Exception {
        File staging = new File(root, ".staging");
        File previous = new File(staging, "previous");
        if (previous.exists()) throw new IOException("plugin staging contains an unrecovered backup");
        Files.deleteTree(staging);
        File extract = new File(staging, "extract");
        if (!extract.mkdirs()) throw new IOException("cannot create plugin staging folder");
        try {
            File content = Files.unzip(data, extract);
            Plugin staged = load(content);
            if (!Files.isPackageId(staged.id)) throw new IOException("invalid plugin ID");
            if (!staged.script.isFile()) throw new IOException("the ZIP has no " + staged.script.getName());
            if (id != null) {
                JSONObject dependencies = staged.manifest.optJSONObject("dependencies");
                JSONObject api = dependencies == null ? null : dependencies.optJSONObject("sabicord.api");
                if (staged.manifest.optInt("format") != 1 || !id.equals(staged.id) || !version.equals(staged.version)
                        || api == null || !range.equals(api.optString("version"))) {
                    throw new IOException("plugin manifest does not match the catalog");
                }
            }
            File target = new File(root, staged.id);
            return Files.replaceDirectory(content, target, previous, () -> {
                Plugin installed = load(target);
                beforeCommit.run(installed);
                if (id == null) setEnabled(staged.id, true);
                return installed;
            });
        } finally {
            // Keep the backup if the filesystem could not restore the previous directory.
            if (!previous.exists()) Files.deleteTree(staging);
        }
    }

    public synchronized void remove(String id) throws Exception {
        if (!Files.isPackageId(id)) return;
        Files.deleteTree(new File(root, id));
        Files.deleteTree(storageFile(id));
        Files.deleteTree(dataDirectory(id));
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
        Object old = enabled.opt(id);
        enabled.put(id, on);
        try {
            save();
        } catch (Exception error) {
            enabled.put(id, old);
            throw error;
        }
    }

    synchronized Plugin installed(String id) throws Exception {
        if (!Files.isPackageId(id)) throw new IllegalArgumentException("invalid plugin ID");
        File directory = new File(root, id);
        return directory.isDirectory() ? load(directory) : null;
    }

    /** Where a plugin's storage lives (plugin settings and data; kept apart from its files so updates keep it). */
    public File storageFile(String id) {
        return new File(root.getParentFile(), "storage/" + id + ".json");
    }

    /** Where files a plugin saves (images it asked the user for) live; removed with the plugin. */
    public File dataDirectory(String id) {
        return new File(root.getParentFile(), "storage/" + id);
    }

    private void save() throws Exception {
        Files.write(stateFile, state.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    private static Plugin load(File directory) throws Exception {
        return new Plugin(new JSONObject(Files.readText(new File(directory, "manifest.json"))), directory);
    }
}
