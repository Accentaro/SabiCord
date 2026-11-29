package app.sabicord.themes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Small file and download helpers for theme packages. */
public final class Files {
    /** Larger inputs are refused: a theme package is a manifest, JSON and a few images. */
    public static final int MAX_BYTES = 32 << 20;
    private static final Pattern PACKAGE_ID = Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,99}");

    private Files() {}

    public static boolean isPackageId(String id) { return PACKAGE_ID.matcher(id).matches(); }

    public static String readText(File file) throws IOException {
        return new String(readBytes(file), StandardCharsets.UTF_8);
    }

    public static byte[] readBytes(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return read(in);
        }
    }

    public static void write(File file, byte[] bytes) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
        File temporary = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temporary)) {
            out.write(bytes);
        }
        if (!temporary.renameTo(file)) throw new IOException("cannot write " + file);
    }

    public static byte[] read(InputStream in) throws IOException {
        return read(in, MAX_BYTES, "file");
    }

    private static byte[] read(InputStream in, int limit, String kind) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1 << 16];
        for (int n; (n = in.read(buffer)) > 0; ) {
            if (n > limit - out.size()) throw new IOException(kind + " exceeds the size limit");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    /** Downloads {@code url}. Call off the main thread. */
    public static byte[] download(String url) throws IOException {
        return download(new URL(url), MAX_BYTES, false);
    }

    public static byte[] download(URL url, int limit, boolean httpsOnly) throws IOException {
        if (!"https".equals(url.getProtocol()) && (httpsOnly || !"http".equals(url.getProtocol()))) {
            throw new IOException("unsupported download protocol");
        }
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (httpsOnly) connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "Sabicord");
        try {
            int status = connection.getResponseCode();
            if (status / 100 != 2) throw new IOException("HTTP " + status + " for " + url);
            try (InputStream in = connection.getInputStream()) {
                return read(in, limit, "download");
            }
        } finally {
            connection.disconnect();
        }
    }

    public static boolean isZip(byte[] data) {
        return data.length > 4 && data[0] == 'P' && data[1] == 'K' && data[2] == 3 && data[3] == 4;
    }

    /** Extracts a ZIP into {@code staging}. The manifest may sit at the root or inside one top-level folder. */
    public static File unzip(byte[] data, File staging) throws Exception {
        int remaining = MAX_BYTES;
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(data))) {
            for (java.util.zip.ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.isDirectory()) continue;
                File file = ThemePackage.resolve(staging, entry.getName());
                byte[] bytes = read(zip, remaining, "package");
                remaining -= bytes.length;
                write(file, bytes);
            }
        }
        if (new File(staging, "manifest.json").isFile()) return staging;
        File[] children = staging.listFiles();
        if (children != null && children.length == 1 && new File(children[0], "manifest.json").isFile()) return children[0];
        throw new IOException("the ZIP has no manifest.json");
    }

    public static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (file.exists() && !file.delete()) file.deleteOnExit();
    }

    /** Replaces an installed package, keeping its backup if restoration fails. */
    public static <T> T replaceDirectory(File source, File target, File backup,
                                         java.util.concurrent.Callable<T> finish) throws Exception {
        String id = target.getName();
        if (target.exists() && !target.renameTo(backup)) throw new IOException("cannot stage " + id);
        T installed;
        try {
            if (!source.renameTo(target)) throw new IOException("cannot install " + id);
            installed = finish.call();
        } catch (Exception error) {
            deleteTree(target);
            if (backup.exists() && !backup.renameTo(target)) {
                throw new IOException("cannot restore " + id + " from " + backup.getName(), error);
            }
            throw error;
        }
        deleteTree(backup);
        return installed;
    }
}
