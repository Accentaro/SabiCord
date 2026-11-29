package app.sabicord.plugins;

import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import java.util.List;
import java.util.regex.Pattern;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;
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
public final class ChatBridge {
    private static final Pattern GIF_CDN = Pattern.compile("^https://(static\\.klipy\\.com|media[0-9]*\\.tenor\\.com|media[0-9]*\\.giphy\\.com)/.+");

    private final int uriProp, onProp, pressEvent;
    private final NodeTree tree;
    private final Diagnostics diagnostics;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile HostViews views;

    public ChatBridge(NodeTree tree, PropTable props, Diagnostics diagnostics) {
        this.tree = tree;
        this.diagnostics = diagnostics;
        uriProp = props.id("uri");
        onProp = props.id("on");
        pressEvent = props.id("press");
    }

    public void setViews(HostViews views) { this.views = views; }

    NodeTree.Node composer() {
        List<NodeTree.Node> matches = tree.find("composer");
        for (int i = matches.size() - 1; i >= 0; i--) {
            NodeTree.Node node = matches.get(i);
            if ("input".equals(node.type)) return node;
        }
        return null;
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
        return DispatchFilter.filter(frame, (node, event) -> {
            String url = event == pressEvent ? gif(node) : null;
            return url != null && pick.cancel(url);
        });
    }

    private String gif(int id) {
        synchronized (tree) {
            NodeTree.Node cell = tree.get(id);
            if (cell == null || !"stack".equals(cell.type) || cell.children.length != 1 || !cell.props.containsKey(onProp)) return null;
            NodeTree.Node image = tree.get(cell.children[0]);
            if (image == null || !"image".equals(image.type)) return null;
            String uri = image.string(uriProp);
            return uri != null && GIF_CDN.matcher(uri).matches() ? uri : null;
        }
    }

    // ---- chat box -------------------------------------------------------------------------------------------------

    /**
     * Types {@code text} into the chat box at the cursor. Returns false when no chat box is on screen. The insertion
     * is posted to the main thread and not awaited, so a pick never holds up the tap being delivered.
     */
    public boolean insertText(String text) {
        HostViews hostViews = views;
        int node;
        boolean focus;
        synchronized (tree) {
            NodeTree.Node target = composer();
            node = target == null ? -1 : target.id;
            focus = tree.find("xp-sheet").isEmpty();
        }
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
                if (focus) input.requestFocus();
            } catch (Throwable error) {
                diagnostics.error("insertText", error);
            }
        });
        return true;
    }

    void clearIf(int node, String expected) {
        HostViews hostViews = views;
        if (hostViews != null) main.post(() -> {
            EditText input = findEditText(hostViews.get(node));
            if (input != null && expected.contentEquals(input.getText())) input.getText().clear();
        });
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
