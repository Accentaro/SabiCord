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

/** Small file and download helpers for theme packages. */
public final class Files {
    /** Larger inputs are refused: a theme package is a manifest, JSON and a few images. */
    public static final int MAX_BYTES = 32 << 20;

    private Files() {}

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
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1 << 16];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > MAX_BYTES) throw new IOException("file is larger than " + (MAX_BYTES >> 20) + " MB");
        }
        return out.toByteArray();
    }

    /** Downloads {@code url}. Call off the main thread. */
    public static byte[] download(String url) throws IOException {
        if (!url.startsWith("https://") && !url.startsWith("http://")) throw new IOException("not a web link: " + url);
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "Sabicord");
        try {
            int status = connection.getResponseCode();
            if (status / 100 != 2) throw new IOException("HTTP " + status + " for " + url);
            try (InputStream in = connection.getInputStream()) {
                return read(in);
            }
        } finally {
            connection.disconnect();
        }
    }

    public static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (file.exists() && !file.delete()) file.deleteOnExit();
    }
}
