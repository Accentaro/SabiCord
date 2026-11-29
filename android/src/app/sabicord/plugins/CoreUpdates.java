package app.sabicord.plugins;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.function.BiConsumer;

import org.json.JSONObject;

import app.sabicord.themes.Files;

/** Local QuickJS update slots. Only the public key baked into the loader can authorize a new bundle. */
public final class CoreUpdates {
    private static final int LOADER_API = 1;
    private static final int MAX_MANIFEST = 8192;
    private static final int MAX_BUNDLE = 256 * 1024;
    private static final Base64.Decoder DECODE = Base64.getDecoder();

    private final Path root;
    private final long phoenix;
    private final String key;

    public CoreUpdates(File root, long phoenix) { this(root, phoenix, Bootstrap.UPDATE_KEY); }

    CoreUpdates(File root, long phoenix, String key) {
        this.root = root.toPath();
        this.phoenix = phoenix;
        this.key = key;
    }

    public boolean enabled() { return !key.isEmpty(); }

    boolean hasLocalBundle() {
        return enabled() && (exists("pending.json") || exists("active.json") || exists("previous.json"));
    }

    public long stage(String link) throws Exception {
        if (!enabled()) throw new IOException("this loader has no core update signing key");
        URI url = new URI(link);
        if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null
                || !url.getPath().endsWith("/core.json") || url.getQuery() != null || url.getFragment() != null) {
            throw new IOException("enter an HTTPS link to a core.json file");
        }
        JSONObject envelope = json(Files.download(url.toURL(), MAX_MANIFEST, true));
        Manifest manifest = authenticate(envelope);
        byte[] code = Files.download(url.resolve("core/" + manifest.sequence + ".js").toURL(), manifest.size, true);
        verifyBundle(manifest, code);
        envelope.put("bundle", Base64.getEncoder().encodeToString(code));
        synchronized (this) {
            long floor = attempted();
            for (String slot : new String[]{"pending.json", "active.json", "previous.json"}) {
                Bundle saved = read(slot, (label, error) -> {});
                if (saved != null) floor = Math.max(floor, saved.sequence);
            }
            if (manifest.sequence <= floor) throw new IOException("this bundle is already staged or superseded");
            write("pending.json", bytes(envelope.toString()));
        }
        return manifest.sequence;
    }

    interface Boot<T> { T start(String source, String filename); }

    synchronized <T> T boot(String builtin, Boot<T> loader, BiConsumer<String, Exception> report) {
        if (hasLocalBundle()) {
            Bundle active = read("active.json", report);
            Bundle pending = read("pending.json", report);
            boolean tryPending = false;
            if (pending != null) {
                try {
                    if (pending.sequence > attempted() && (active == null || pending.sequence > active.sequence)) {
                        // Consume the trial before evaluating it so a process crash does not retry it indefinitely.
                        write("attempted", bytes(Long.toString(pending.sequence)));
                        tryPending = true;
                    }
                    java.nio.file.Files.deleteIfExists(root.resolve("pending.json"));
                } catch (Exception error) {
                    report.accept("core update trial", error);
                }
            }
            if (tryPending) {
                T started = tryBundle(pending, loader, report);
                if (started != null) {
                    try {
                        if (active != null) write("previous.json", active.encoded);
                        write("active.json", pending.encoded);
                    } catch (Exception error) {
                        report.accept("save last good core bundle", error);
                    }
                    return started;
                }
            }
            T started = tryBundle(active, loader, report);
            if (started != null) return started;
            started = tryBundle(read("previous.json", report), loader, report);
            if (started != null) return started;
        }
        return loader.start(builtin, "bootstrap.js");
    }

    private Manifest authenticate(JSONObject envelope) throws Exception {
        byte[] data = DECODE.decode(envelope.getString("manifest"));
        byte[] signed = DECODE.decode(envelope.getString("signature"));
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initVerify(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(DECODE.decode(key))));
        signature.update(data);
        if (data.length > MAX_MANIFEST || !signature.verify(signed)) throw new IOException("core manifest signature is invalid");
        JSONObject manifest = json(data);
        long size = manifest.getLong("size");
        long sequence = manifest.getLong("sequence");
        if (manifest.getInt("format") != 1 || manifest.getInt("loaderApi") != LOADER_API
                || manifest.getLong("phoenixBuild") != phoenix || sequence <= 0 || size < 1 || size > MAX_BUNDLE) {
            throw new IOException("core manifest is incompatible with this loader or Phoenix build");
        }
        return new Manifest(sequence, (int) size, DECODE.decode(manifest.getString("sha256")));
    }

    private static void verifyBundle(Manifest manifest, byte[] code) throws Exception {
        if (code.length != manifest.size || !MessageDigest.isEqual(manifest.hash, MessageDigest.getInstance("SHA-256").digest(code))) {
            throw new IOException("core bundle verification failed");
        }
    }

    private Bundle read(String slot, BiConsumer<String, Exception> report) {
        if (!exists(slot)) return null;
        try (java.io.InputStream in = java.nio.file.Files.newInputStream(root.resolve(slot))) {
            byte[] encoded = Files.read(in, MAX_BUNDLE * 2, "core update");
            JSONObject stored = json(encoded);
            Manifest manifest = authenticate(stored);
            byte[] code = DECODE.decode(stored.getString("bundle"));
            verifyBundle(manifest, code);
            return new Bundle(manifest.sequence, new String(code, StandardCharsets.UTF_8), encoded);
        } catch (Exception error) {
            report.accept("verify " + slot, error);
            return null;
        }
    }

    private static <T> T tryBundle(Bundle bundle, Boot<T> loader, BiConsumer<String, Exception> report) {
        if (bundle == null) return null;
        String filename = "core/" + bundle.sequence + ".js";
        try {
            return loader.start(bundle.source, filename);
        } catch (RuntimeException error) {
            report.accept("load " + filename, error);
            return null;
        }
    }

    private long attempted() throws IOException {
        return exists("attempted") ? Long.parseLong(Files.readText(root.resolve("attempted").toFile())) : 0;
    }

    private boolean exists(String name) { return java.nio.file.Files.isRegularFile(root.resolve(name)); }

    private void write(String name, byte[] value) throws IOException {
        java.nio.file.Files.createDirectories(root);
        Path temporary = java.nio.file.Files.createTempFile(root, ".core-", ".tmp");
        try {
            java.nio.file.Files.write(temporary, value);
            java.nio.file.Files.move(temporary, root.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            java.nio.file.Files.deleteIfExists(temporary);
        }
    }

    private static JSONObject json(byte[] input) throws org.json.JSONException { return new JSONObject(new String(input, StandardCharsets.UTF_8)); }
    private static byte[] bytes(String input) { return input.getBytes(StandardCharsets.UTF_8); }

    private static final class Manifest {
        final long sequence;
        final int size;
        final byte[] hash;

        Manifest(long sequence, int size, byte[] hash) { this.sequence = sequence; this.size = size; this.hash = hash; }
    }

    private static final class Bundle {
        final long sequence;
        final String source;
        final byte[] encoded;

        Bundle(long sequence, String source, byte[] encoded) { this.sequence = sequence; this.source = source; this.encoded = encoded; }
    }
}
