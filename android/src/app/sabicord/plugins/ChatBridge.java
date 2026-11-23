package app.sabicord.plugins;

import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.PropTable;

/**
 * The chat parts plugins can reach: picking a GIF ({@code messages.onBeforeSend} with {@code location: 'gif_reply'},
 * which may cancel the send) and the chat box ({@code chat.insertText}).
 *
 * From the op stream (356.7, verified): a GIF in the picker is a tappable {@code stack} whose only child is an
 * {@code image} from a GIF provider's CDN; category tiles add a label, stickers come from Discord's CDN, so neither
 * matches. The chat box is the {@code input} node with the semantic id {@code composer}; its host view is an
 * {@link EditText}, so inserting there types into the chat box the way the keyboard does.
 *
 * Taps reach the guest through {@code WasmRuntime.nativeDispatch}: a single view-event frame ({@code 4 zero bytes,
 * 01 01, i32 node, u16 event, payload}) or a batch ({@code 04}, 16-byte header whose u32 at 12 is the header data
 * length, then {u32 length, frame} entries). A cancelled pick drops that one press frame, so no message is created.
 */
public final class ChatBridge implements OpVisitor {
    private static final Pattern GIF_CDN = Pattern.compile("^https://(static\\.klipy\\.com|media[0-9]*\\.tenor\\.com|media[0-9]*\\.giphy\\.com)/.+");

    private final int accessibilityId, uriProp, onProp, pressEvent;
    private final Diagnostics diagnostics;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile HostViews views;

    // Guest thread.
    private final Map<Integer, String> types = new HashMap<>();
    private final Map<Integer, Boolean> tappable = new HashMap<>();
    private final Map<Integer, String> imageUris = new HashMap<>();
    private int current = -1;
    /** GIF cell node to its GIF's URL. Read on the host's event thread (wasm-guest) when a tap arrives. */
    private final Map<Integer, String> gifCells = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile int composer = -1;

    public ChatBridge(PropTable props, Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
        accessibilityId = props.id("accessibilityId");
        uriProp = props.id("uri");
        onProp = props.id("on");
        pressEvent = props.id("press");
    }

    public void setViews(HostViews views) { this.views = views; }

    // ---- op stream ------------------------------------------------------------------------------------------------

    @Override
    public void create(int id, String type, int propsStart) {
        current = id;
        types.put(id, type);
    }

    @Override
    public void update(int id) { current = -1; }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (!topLevel || node != current) return;
        if (prop == onProp) tappable.put(node, true);
        else if (prop == uriProp && tag == 6) imageUris.put(node, OpWalker.readString(batch.bytes(), at));
        else if (prop == accessibilityId && tag == 6 && "composer".equals(OpWalker.readString(batch.bytes(), at))
                && "input".equals(types.get(node))) composer = node;
    }

    @Override
    public void children(int parent, int[] ids) {
        if (ids.length == 1 && "stack".equals(types.get(parent)) && tappable.containsKey(parent) && "image".equals(types.get(ids[0]))) {
            String uri = imageUris.get(ids[0]);
            if (uri != null && GIF_CDN.matcher(uri).matches()) gifCells.put(parent, uri);
        }
    }

    @Override
    public void deleted(int[] ids) {
        for (int id : ids) {
            gifCells.remove(id);
            types.remove(id);
            tappable.remove(id);
            imageUris.remove(id);
            if (id == composer) composer = -1;
        }
    }

    // ---- taps -----------------------------------------------------------------------------------------------------

    /** Decides whether a picked GIF is sent; true cancels it. */
    public interface GifPick {
        boolean cancel(String url);
    }

    /**
     * The dispatch frame without the presses on GIFs that plugins cancelled, or null to pass it on unchanged. Runs on
     * the thread that delivers the tap (the host's wasm-guest thread).
     */
    public byte[] filter(byte[] frame, GifPick pick) {
        if (gifCells.isEmpty()) return null;
        return DispatchFilter.filter(frame, (node, event) -> {
            String url = event == pressEvent ? gifCells.get(node) : null;
            return url != null && pick.cancel(url);
        });
    }

    // ---- chat box -------------------------------------------------------------------------------------------------

    /**
     * Types {@code text} into the chat box at the cursor. Returns false when no chat box is on screen. The insertion
     * is posted to the main thread and not awaited, so a pick never holds up the tap being delivered.
     */
    public boolean insertText(String text) {
        HostViews hostViews = views;
        int node = composer;
        if (hostViews == null || node == -1) return false;
        main.post(() -> {
            try {
                EditText input = findEditText(hostViews.get(node));
                if (input == null) {
                    diagnostics.info("chat box not found for insertText");
                    return;
                }
                Editable editable = input.getText();
                int cursor = Math.max(0, input.getSelectionEnd());
                editable.insert(Math.min(cursor, editable.length()), text);
                input.requestFocus();
            } catch (Throwable error) {
                diagnostics.error("insertText", error);
            }
        });
        return true;
    }

    private static EditText findEditText(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findEditText(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
