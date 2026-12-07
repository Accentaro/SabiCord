package app.sabicord.plugins;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.sabicord.Diagnostics;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Gives plugins a message before Discord sends it (see {@code messages.onBeforeSend}).
 *
 * The Rust guest makes every REST call through the host with {@code GuestHost.invoke}. A call frame is a 16-byte
 * header ({@code u32} at 12 = length of the arguments), the arguments (tagged values, the same encoding as UI props),
 * then the raw request body. A message is sent with {@code POST} (edited with {@code PATCH}) to
 * {@code /api/v<n>/channels/<id>/messages}, with a JSON body. Calls are recognised by that content, not by method
 * number, so a Discord update that renumbers the bridge does not matter. Only {@code content} changes; the frame keeps
 * its header and arguments and gets the new body.
 *
 * Bodies carry message text, so nothing here is ever logged.
 */
public final class MessageHook {
    private static final Pattern MESSAGES = Pattern.compile("^https://[^/]+/api/v\\d+/channels/(\\d+)/messages(/\\d+)?$");

    private final PluginRuntime runtime;
    private final Diagnostics diagnostics;

    public MessageHook(PluginRuntime runtime, Diagnostics diagnostics) {
        this.runtime = runtime;
        this.diagnostics = diagnostics;
    }

    public void install(ClassLoader loader) {
        XposedHelpers.findAndHookMethod(app.sabicord.HostBridge.find("GuestHost", loader), "invoke", byte[].class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam call) {
                GifProviders providers = runtime.gifProviders();
                if (providers.enabled()) {
                    byte[] frame = (byte[]) call.args[0];
                    String[] request = gifRequest(frame);
                    if (request != null && "GET".equals(request[0])) {
                        int id = integerArgument(frame, GifProviders.REQUEST_ID);
                        if (id >= 0) providers.request(id, request[1]);
                    }
                }
                if (!runtime.hasMessageHooks()) return;
                try {
                    byte[] rewritten = rewrite((byte[]) call.args[0]);
                    if (rewritten != null) call.args[0] = rewritten;
                } catch (Throwable error) {
                    diagnostics.error("message hook", new IllegalStateException(error.getClass().getSimpleName()));
                }
            }
        });
    }

    private static String[] gifRequest(byte[] frame) {
        if (frame == null || frame.length < 21 || frame[0] == 0 || frame[16] != 8) return null;
        int argumentLength = i32(frame, 12);
        if (argumentLength < 5 || argumentLength > frame.length - 16) return null;
        String[] request = methodAndUrl(frame, argumentLength + 16);
        return request != null && request[1].contains("/gifs/") ? request : null;
    }

    static int integerArgument(byte[] frame, int field) {
        if (frame.length < 21 || frame[16] != 8) return -1;
        int length = i32(frame, 12);
        if (length < 5 || length > frame.length - 16) return -1;
        int end = 16 + length;
        int[] at = {21};
        for (int fields = i32(frame, 17); fields > 0 && end - at[0] >= 3; fields--) {
            int key = (frame[at[0]] & 255) | ((frame[at[0] + 1] & 255) << 8);
            int tag = frame[at[0] + 2] & 255;
            at[0] += 3;
            if (key == field) return tag == 3 && end - at[0] >= 4 ? i32(frame, at[0]) : -1;
            if (!skip(frame, at, tag, end)) return -1;
        }
        return -1;
    }

    /** The frame with plugins' changes to the message text, or null when it is not a message or nothing changed. */
    private byte[] rewrite(byte[] frame) throws Exception {
        if (frame == null || frame.length < 17) return null;
        int argsLength = i32(frame, 12);
        int bodyStart = 16 + argsLength;
        // Only calls with a JSON body can be messages; this check keeps the hook cheap for everything else.
        if (argsLength <= 0 || bodyStart >= frame.length || frame[bodyStart] != '{') return null;
        String[] request = methodAndUrl(frame, bodyStart);
        if (request == null) return null;
        boolean edit = "PATCH".equals(request[0]);
        if (!edit && !"POST".equals(request[0])) return null;
        Matcher match = MESSAGES.matcher(request[1]);
        if (!match.matches() || (edit != (match.group(2) != null))) return null;

        JSONObject body = new JSONObject(new String(frame, bodyStart, frame.length - bodyStart, StandardCharsets.UTF_8));
        String content = body.optString("content", "");
        if (content.isEmpty()) return null;
        String changed = runtime.beforeSend(content, match.group(1), edit);
        if (changed == null || changed.equals(content)) return null;
        body.put("content", changed);
        byte[] newBody = body.toString().getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[bodyStart + newBody.length];
        System.arraycopy(frame, 0, out, 0, bodyStart);
        System.arraycopy(newBody, 0, out, bodyStart, newBody.length);
        return out;
    }

    /**
     * The HTTP method and URL among the arguments' top-level string fields: the method is an upper-case verb and the
     * URL starts with https://. Null when the arguments are not an object of tagged values.
     */
    private static String[] methodAndUrl(byte[] frame, int end) {
        int[] at = {16};
        if ((frame[at[0]++] & 0xff) != 8) return null;
        int count = i32(frame, at[0]);
        at[0] += 4;
        String method = null, url = null;
        for (int i = 0; i < count && at[0] < end; i++) {
            at[0] += 2; // field id
            int tag = frame[at[0]++] & 0xff;
            if (tag == 6) {
                int length = i32(frame, at[0]);
                if (length < 0 || at[0] + 4 + length > end) return null;
                String text = new String(frame, at[0] + 4, length, StandardCharsets.UTF_8);
                if (text.matches("GET|POST|PATCH|PUT|DELETE")) method = text;
                else if (text.startsWith("https://")) url = text;
                at[0] += 4 + length;
            } else if (!skip(frame, at, tag, end)) {
                return null;
            }
        }
        return method == null || url == null ? null : new String[] {method, url};
    }

    /** Skips one tagged value; false on anything unknown or out of bounds. */
    private static boolean skip(byte[] frame, int[] at, int tag, int end) {
        switch (tag) {
            case 0: case 1: case 2: return true;
            case 3: at[0] += 4; return at[0] <= end;
            case 4: case 5: at[0] += 8; return at[0] <= end;
            case 6: { int n = i32(frame, at[0]); at[0] += 4 + n; return n >= 0 && at[0] <= end; }
            case 7: {
                int n = i32(frame, at[0]);
                at[0] += 4;
                for (int i = 0; i < n; i++) if (at[0] >= end || !skip(frame, at, frame[at[0]++] & 0xff, end)) return false;
                return true;
            }
            case 8: {
                int n = i32(frame, at[0]);
                at[0] += 4;
                for (int i = 0; i < n; i++) {
                    at[0] += 2;
                    if (at[0] >= end || !skip(frame, at, frame[at[0]++] & 0xff, end)) return false;
                }
                return true;
            }
            default: return false;
        }
    }

    private static int i32(byte[] frame, int at) {
        if (at < 0 || at + 4 > frame.length) return -1;
        return (frame[at] & 0xff) | (frame[at + 1] & 0xff) << 8 | (frame[at + 2] & 0xff) << 16 | (frame[at + 3] & 0xff) << 24;
    }
}
