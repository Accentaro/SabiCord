package app.sabicord;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import app.sabicord.plugins.PluginRepository;
import app.sabicord.themes.Files;
import app.sabicord.themes.ThemePackage;
import app.sabicord.themes.ThemeRepository;

/** Updates installed add-ons from a catalog the user explicitly chooses. */
public final class HostedCatalog {
    private static final int API_MAJOR = 2;
    private static final Pattern API_RANGE = Pattern.compile(">=(\\d+) <(\\d+)");
    private static final Pattern VERSION = Pattern.compile(
            "(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");

    private HostedCatalog() {}

    public static final class Result {
        public int updated;
        public final List<String> failures = new ArrayList<>();
    }

    public static Result update(String link, long build, PluginRepository plugins, ThemeRepository themes) throws Exception {
        URI url = new URI(link);
        if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null
                || !url.getPath().endsWith("/index.json") || url.getQuery() != null || url.getFragment() != null) {
            throw new IOException("enter an HTTPS link to an index.json file");
        }
        JSONObject index = new JSONObject(new String(Files.download(url.toURL(), 1 << 20, true), StandardCharsets.UTF_8));
        JSONArray builds = index.getJSONArray("phoenixBuilds");
        boolean supported = false;
        for (int i = 0; i < builds.length(); i++) supported |= builds.getLong(i) == build;
        if (index.getInt("format") != 1 || !supported) throw new IOException("catalog does not support this Phoenix build");

        Result result = new Result();
        Map<String, String> installed = new LinkedHashMap<>();
        for (PluginRepository.Plugin plugin : plugins.list(result.failures)) {
            if (plugin.sabicord) installed.put("plugin/" + plugin.id, plugin.version);
        }
        for (ThemePackage theme : themes.list(result.failures)) {
            if (!theme.fromPlugin) installed.put("theme/" + theme.id, theme.version);
        }
        Map<String, JSONObject> updates = new LinkedHashMap<>();
        JSONArray packages = index.getJSONArray("packages");
        for (int i = 0; i < packages.length(); i++) {
            JSONObject entry = packages.getJSONObject(i);
            String kind = entry.getString("kind");
            String id = entry.getString("id");
            String key = kind + "/" + id;
            String current = installed.get(key);
            if (current == null || !Files.isPackageId(id)) continue;
            String version = entry.getString("version");
            if (!newer(version, current)) continue;
            if (kind.equals("plugin") && !supportsApi(entry.optString("apiRange"))) continue;
            JSONObject previous = updates.get(key);
            if (previous == null || newer(version, previous.getString("version"))) updates.put(key, entry);
        }
        for (Map.Entry<String, JSONObject> update : updates.entrySet()) {
            String key = update.getKey();
            try {
                JSONObject entry = update.getValue();
                String id = entry.getString("id");
                String version = entry.getString("version");
                byte[] bytes = packageBytes(url, key, entry, version);
                boolean changed = key.startsWith("plugin/")
                        ? plugins.update(bytes, id, installed.get(key), version, entry.getString("apiRange"))
                        : themes.update(bytes, id, installed.get(key), version);
                if (changed) result.updated++;
            } catch (Exception error) {
                result.failures.add(key + ": " + error.getMessage());
            }
        }
        return result;
    }

    private static byte[] packageBytes(URI url, String key, JSONObject entry, String version) throws Exception {
        String path = "packages/" + key + "/" + version + ".zip";
        if (!path.equals(entry.getString("path"))) throw new IOException("invalid package path");
        long size = entry.getLong("size");
        if (size < 1 || size > Files.MAX_BYTES) throw new IOException("invalid package size");
        byte[] bytes = Files.download(url.resolve(path).toURL(), (int) size, true);
        String hash = String.format(java.util.Locale.ROOT, "%064x", new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(bytes)));
        if (bytes.length != size || !hash.equals(entry.getString("sha256")) || !Files.isZip(bytes)) {
            throw new IOException("package verification failed");
        }
        return bytes;
    }

    static boolean supportsApi(String range) {
        Matcher match = API_RANGE.matcher(range);
        if (!match.matches()) return false;
        BigInteger major = BigInteger.valueOf(API_MAJOR);
        return new BigInteger(match.group(1)).compareTo(major) <= 0 && new BigInteger(match.group(2)).compareTo(major) > 0;
    }

    static boolean newer(String candidate, String current) {
        if (candidate.length() > 64) return false;
        Matcher next = VERSION.matcher(candidate);
        if (!next.matches()) return false;
        if (current.isEmpty()) return true;
        Matcher installed = VERSION.matcher(current);
        if (!installed.matches()) return false;
        for (int i = 1; i <= 3; i++) {
            int order = new BigInteger(next.group(i)).compareTo(new BigInteger(installed.group(i)));
            if (order != 0) return order > 0;
        }
        String left = next.group(4), right = installed.group(4);
        if (right == null) return false;
        if (left == null) return true;
        String[] nextIds = left.split("\\."), installedIds = right.split("\\.");
        for (int i = 0; i < Math.min(nextIds.length, installedIds.length); i++) {
            boolean nextNumber = nextIds[i].matches("[0-9]+");
            boolean installedNumber = installedIds[i].matches("[0-9]+");
            int order = nextNumber && installedNumber ? new BigInteger(nextIds[i]).compareTo(new BigInteger(installedIds[i]))
                    : nextNumber != installedNumber ? (nextNumber ? -1 : 1) : nextIds[i].compareTo(installedIds[i]);
            if (order != 0) return order > 0;
        }
        return nextIds.length > installedIds.length;
    }
}
