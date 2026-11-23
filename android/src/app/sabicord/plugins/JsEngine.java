package app.sabicord.plugins;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A QuickJS-ng engine (native library {@code libsabicord_js.so}, built by tools/build-native.sh). Not thread-safe:
 * {@link PluginRuntime} uses one engine from one thread. JS calls Java through the global {@code __host(name, json)}.
 */
public final class JsEngine implements AutoCloseable {
    /** Answers {@code __host(name, json)}; returns a string for JS, or null for undefined. */
    public interface Host {
        String call(String name, String json) throws Exception;
    }

    private static final Map<Long, Host> HOSTS = new ConcurrentHashMap<>();
    private static boolean loaded;

    private final long context;

    /** Loads the native library through the module's own class loader, which LSPatch points at the module's libs. */
    public static synchronized void load() {
        if (loaded) return;
        System.loadLibrary("sabicord_js");
        loaded = true;
    }

    public JsEngine(Host host) {
        load();
        context = nativeCreate();
        if (context == 0) throw new IllegalStateException("QuickJS could not start");
        HOSTS.put(context, host);
    }

    /** Evaluates global code and returns its value: the string itself, JSON for other values, null for undefined. */
    public String eval(String code, String file, int timeoutMs) {
        byte[] result = nativeEval(context, code.getBytes(StandardCharsets.UTF_8), file, timeoutMs);
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        HOSTS.remove(context);
        nativeDestroy(context);
    }

    /** Called from native code for {@code __host}. */
    @SuppressWarnings("unused")
    private static byte[] onHost(long context, byte[] name, byte[] json) throws Exception {
        Host host = HOSTS.get(context);
        if (host == null) throw new IllegalStateException("engine closed");
        String answer = host.call(new String(name, StandardCharsets.UTF_8), json == null ? null : new String(json, StandardCharsets.UTF_8));
        return answer == null ? null : answer.getBytes(StandardCharsets.UTF_8);
    }

    private static native long nativeCreate();

    private static native void nativeDestroy(long context);

    private static native byte[] nativeEval(long context, byte[] code, String file, int timeoutMs);
}
