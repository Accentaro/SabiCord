package app.sabicord;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.json.JSONObject;

import app.sabicord.plugins.PluginRepository;
import app.sabicord.themes.Files;

/** Makes the APK's first-party packages available without overwriting imports or enabling plugins. */
final class BundledPackages {
    private BundledPackages() {}

    static void install(File root, PluginRepository plugins, Diagnostics diagnostics) {
        InputStream bundle = BundledPackages.class.getResourceAsStream("/assets/sabicord/bundled.zip");
        if (bundle == null) return;
        try (ZipInputStream zip = new ZipInputStream(bundle)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                String name = entry.getName();
                int slash = name.indexOf('/');
                if (slash < 0 || !name.endsWith(".zip")) continue;
                String kind = name.substring(0, slash);
                if (!kind.equals("plugins") && !kind.equals("themes")) continue;
                String id = name.substring(slash + 1, name.length() - 4);
                if (!Files.isPackageId(id)) continue;
                File done = new File(root, "bundled/" + kind + "/" + id);
                if (done.isFile()) continue;
                try {
                    File target = new File(root, kind + "/packages/" + id);
                    if (!target.exists()) seed(Files.read(zip), target, id, kind.equals("plugins") ? plugins : null);
                    Files.write(done, new byte[0]);
                } catch (Exception error) {
                    diagnostics.error("bundled package " + id, error);
                }
            }
        } catch (IOException error) {
            diagnostics.error("bundled packages", error);
        }
    }

    private static void seed(byte[] data, File target, String id, PluginRepository plugins) throws Exception {
        File staging = new File(target.getParentFile(), ".bundled-staging");
        Files.deleteTree(staging);
        if (!staging.mkdirs()) throw new IOException("cannot stage bundled package");
        try {
            File content = Files.unzip(data, staging);
            JSONObject manifest = new JSONObject(Files.readText(new File(content, "manifest.json")));
            if (!id.equals(manifest.getString("id"))) throw new IOException("bundled package ID mismatch");
            if (plugins != null) plugins.setEnabled(id, false);
            if (!content.renameTo(target)) throw new IOException("cannot install bundled package");
        } finally {
            Files.deleteTree(staging);
        }
    }
}
