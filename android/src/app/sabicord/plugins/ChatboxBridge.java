package app.sabicord.plugins;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.OpWriter;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.Props;

/**
 * The chat box's look ({@code chatbox.configure}): a background and the user's avatar.
 *
 * The box is the rounded view around the composer's row, found in the op stream as the nearest ancestor of the
 * {@code composer} input with a background and a radius; its row is the ancestor of {@code composer.attachments} that has
 * padding and a gap. No node id or build number is involved.
 *
 * The background is drawn on the host's view for the box, over the drawable the host gave it, which is kept (it has the
 * border) and put back when the plugin lets go.
 *
 * The avatar follows the rules of every node we add: our own ids, appended after the guest's children of the box's
 * parent, deleted with it, events taken out of {@code nativeDispatch}. Its image and status come from the You bar's own
 * avatar, so they stay current; a tap is passed on as a tap on the You bar's profile button, which does what it does
 * there. The row's left padding grows to make room, as an update of its own padding.
 */
public final class ChatboxBridge implements OpVisitor {
    private static final int FIRST_ID = 0x5c000000;
    private static final int LAST_ID = 0x5cffffff;
    private static final String YOU_BAR_BUTTON = "you_bar_profile_button";
    private static final byte[] HTTPS = "https://".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private static final byte[] STATUS_ICON = "res://rn_status_".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    /**
     * In dp: the avatar's size, how far it sits from the box's left edge and bottom (negative: past them, as Valenced's
     * overhangs), the decoration's size (as on the You bar, a fifth bigger) and the gap the row leaves after it.
     * {@code EXTRA} is what the row's left padding grows by: the avatar ends at LEFT + SIZE, the row's content started
     * 11 in (10 of padding, 1 of border).
     */
    private static final float SIZE = 60, LEFT = -7, BOTTOM = -3, GAP = 8, DECORATION = SIZE * 1.2f;
    private static final float EXTRA = LEFT + SIZE + GAP - 11;

    /** What a plugin asked for. */
    static final class Config {
        final boolean showAvatar, showStatus, collapseWhileTyping;
        final String background;
        final int colour;
        final float dim, blur;
        final String image;
        /** How the avatar collapses and returns; 0 milliseconds snaps. */
        final int animationMs;
        final String easing;

        Config(JSONObject options) {
            JSONObject avatar = options.optJSONObject("avatar");
            JSONObject animation = avatar == null ? null : avatar.optJSONObject("animation");
            animationMs = animation == null ? 0 : Math.max(0, animation.optInt("duration", 0));
            easing = animation == null ? "linear" : animation.optString("easing", "linear");
            showAvatar = avatar != null && avatar.optBoolean("show");
            showStatus = avatar != null && avatar.optBoolean("status");
            collapseWhileTyping = avatar != null && avatar.optBoolean("collapseWhileTyping");
            JSONObject background = options.optJSONObject("background");
            this.background = background == null ? "none" : background.optString("kind", "none");
            colour = background == null ? 0 : background.optInt("colour");
            dim = background == null ? 0 : (float) background.optDouble("dim", 0);
            blur = background == null ? 0 : (float) background.optDouble("blur", 0);
            image = background == null ? "" : background.optString("image", "");
        }
    }

    /** Android's interpolator for an easing name of the plugin API; "standard" is the Material curve Discord uses. */
    private static Interpolator interpolator(String easing) {
        switch (easing) {
            case "standard": return new PathInterpolator(0.4f, 0f, 0.2f, 1f);
            case "decelerate": return new DecelerateInterpolator();
            case "accelerate": return new AccelerateInterpolator();
            default: return new LinearInterpolator();
        }
    }

    /** An avatar's collapsed state, for the main thread. */
    private static final class Shown {
        final boolean collapsed;

        Shown(boolean collapsed) { this.collapsed = collapsed; }
    }

    /** The avatar collapsing or returning, with the views that slide because the row's padding changed. */
    private static final class Move {
        final int root;
        final boolean collapsing;
        final int[] sliding;

        Move(int root, boolean collapsing, int[] sliding) {
            this.root = root;
            this.collapsing = collapsing;
            this.sliding = sliding;
        }
    }

    /** A config with its image loaded; replaced as a whole so readers never see one without the other. */
    private static final class Prepared {
        final Config config;
        final Bitmap bitmap;

        Prepared(Config config, Bitmap bitmap) {
            this.config = config;
            this.bitmap = bitmap;
        }
    }

    /** A chat box found in the tree. */
    static final class Box {
        final int colour;
        final float radius, border;
        final int composer;
        int row = -1;

        Box(int colour, float radius, float border, int composer) {
            this.colour = colour;
            this.radius = radius;
            this.border = border;
            this.composer = composer;
        }
    }

    /** The avatar we put in one chat box. */
    private static final class Avatar {
        final int parent, row;
        int root, image, decoration, status, statusImage;
        int[] owned;
        String uri, decorationUri, statusUri;
        boolean collapsed, statusShown;

        Avatar(int parent, int row) {
            this.parent = parent;
            this.row = row;
        }
    }

    private final Diagnostics diagnostics;
    private final Events events;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int accessibilityId, accessibilityLabel, backgroundProp, radiusProp, borderWidthProp, paddingProp, gapProp;
    private final int uriProp, valueProp, absoluteProp, paddingBoxProp, gravityProp, marginProp, widthProp, heightProp;
    private final int directionProp, alignProp, justifyProp, opacityProp, pressEvent, longPressEvent;
    /** Props the avatar takes from the You bar's button, so it reacts to touch the same way. */
    private final int[] copiedProps;

    // Guest thread: the tree as far as we need it.
    private final Map<Integer, String> types = new HashMap<>();
    private final Map<Integer, Integer> parentOf = new HashMap<>();
    private final Map<Integer, int[]> childrenOf = new HashMap<>();
    private final Map<Integer, Integer> colours = new HashMap<>();
    private final Map<Integer, Double> radii = new HashMap<>();
    private final Map<Integer, Double> borders = new HashMap<>();
    private final Map<Integer, float[]> paddings = new HashMap<>();
    private final Set<Integer> gapped = new HashSet<>();
    private final Map<Integer, String> uris = new HashMap<>();
    private final Map<Integer, Boolean> typed = new HashMap<>();
    private final Set<Integer> composers = new HashSet<>();
    private final Set<Integer> attachments = new HashSet<>();
    private int youBar = -1, youBarGroup = -1;
    private Props template;

    // This batch.
    private final Map<Integer, List<int[]>> createdProps = new HashMap<>();
    private final Map<Integer, Integer> createdEnd = new HashMap<>();
    private final Set<Integer> childListsNow = new HashSet<>();
    private final Set<Integer> deletedNow = new HashSet<>();
    private final Set<Integer> paddedNow = new HashSet<>();
    private int creating = -1;

    private final Map<Integer, Avatar> avatars = new HashMap<>();
    private volatile boolean hasAvatars;
    private int nextId = FIRST_ID;

    private volatile Prepared state;
    /** True from the moment a plugin configures the chat box: until then no node is tracked at all. */
    private volatile boolean enabled;
    private volatile Map<Integer, Box> boxes = new ConcurrentHashMap<>();

    private final Map<Integer, Shown> shown = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Move> moves = new ConcurrentLinkedQueue<>();

    // Main thread.
    private HostViews views;
    /** Avatars whose animation is still running: their views are not set to the final state until it ends. */
    private final Set<Integer> animating = new HashSet<>();

    public ChatboxBridge(PropTable props, Events events, Diagnostics diagnostics) {
        this.events = events;
        this.diagnostics = diagnostics;
        accessibilityId = props.id("accessibilityId");
        accessibilityLabel = props.id("accessibilityLabel");
        backgroundProp = props.id("background");
        radiusProp = props.id("radius");
        borderWidthProp = props.id("borderWidth");
        paddingProp = props.id("padding");
        gapProp = props.id("gap");
        uriProp = props.id("uri");
        valueProp = props.id("value");
        absoluteProp = props.id("absolute");
        paddingBoxProp = props.id("paddingBox");
        gravityProp = props.id("gravity");
        marginProp = props.id("margin");
        widthProp = props.id("width");
        heightProp = props.id("height");
        directionProp = props.id("direction");
        alignProp = props.id("align");
        justifyProp = props.id("justify");
        opacityProp = props.id("opacity");
        pressEvent = props.id("press");
        longPressEvent = props.id("longPress");
        copiedProps = new int[] {props.id("role"), props.id("on"), props.id("pressFeedback")};
    }

    // ---- plugin calls (plugin thread) -----------------------------------------------------------------------------

    /** Applies a plugin's options; null puts the chat box back as Discord draws it. */
    public void configure(JSONObject options) {
        Config next = options == null ? null : new Config(options);
        enabled = next != null;
        new Thread(() -> {
            Bitmap bitmap = null;
            if (next != null && next.background.equals("image")) {
                try {
                    bitmap = ChatboxPaint.load(next.image, next.blur);
                } catch (RuntimeException | OutOfMemoryError error) {
                    diagnostics.error("chatbox image", new RuntimeException(error));
                }
            }
            state = next == null ? null : new Prepared(next, bitmap);
            main.post(this::refresh);
        }, "sabicord-chatbox").start();
    }

    // ---- events (the thread the host delivers them on) ------------------------------------------------------------

    /** The dispatch frame without taps on the avatar (null when there are none), which are passed on to the You bar. */
    public byte[] filter(byte[] frame) {
        if (!hasAvatars) return null;
        return DispatchFilter.filter(frame, (node, event) -> {
            if (node < FIRST_ID || node > LAST_ID) return false;
            if (event == pressEvent) events.pressSemantic(YOU_BAR_BUTTON);
            else if (event == longPressEvent) events.longPressSemantic(YOU_BAR_BUTTON);
            return true;
        });
    }

    // ---- op stream (guest thread) ---------------------------------------------------------------------------------

    @Override
    public void create(int id, String type, int propsStart) {
        if (!enabled) return;
        creating = id;
        types.put(id, type);
        createdProps.put(id, new ArrayList<>());
    }

    @Override
    public void update(int id) {
        if (enabled) creating = -1;
    }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (!enabled || !topLevel) return;
        byte[] bytes = batch.bytes();
        if (node == creating) createdProps.get(node).add(new int[] {prop, tag, at});
        if (prop == accessibilityId && tag == 6) {
            String id = OpWalker.readString(bytes, at);
            if (id.equals("composer")) composers.add(node);
            else if (id.equals("composer.attachments")) attachments.add(node);
            else if (id.equals(YOU_BAR_BUTTON)) youBar = node;
        } else if (prop == backgroundProp && (tag == 3 || tag == 4)) {
            colours.put(node, tag == 4 ? (int) OpWalker.readI64(bytes, at) : OpWalker.readI32(bytes, at));
        } else if (prop == radiusProp && tag == 5) {
            radii.put(node, Double.longBitsToDouble(OpWalker.readI64(bytes, at)));
        } else if (prop == borderWidthProp && tag == 5) {
            borders.put(node, Double.longBitsToDouble(OpWalker.readI64(bytes, at)));
        } else if (prop == paddingProp && tag == 9) {
            float[] rect = new float[4];
            for (int i = 0; i < 4; i++) rect[i] = Float.intBitsToFloat(OpWalker.readI32(bytes, at + 4 * i));
            paddings.put(node, rect);
            paddedNow.add(node);
        } else if (prop == gapProp) {
            gapped.add(node);
        } else if (prop == uriProp && tag == 6 && "image".equals(types.get(node))
                && (OpWalker.stringStartsWith(bytes, at, HTTPS) || OpWalker.stringStartsWith(bytes, at, STATUS_ICON))) {
            uris.put(node, OpWalker.readString(bytes, at));
        } else if (prop == valueProp && tag == 6 && "input".equals(types.get(node))) {
            // Only whether there is text: a string is its length, then its bytes.
            typed.put(node, OpWalker.readI32(bytes, at) > 0);
        }
    }

    @Override
    public void propsEnd(int node, int end) {
        if (!enabled) return;
        if (node == creating) createdEnd.put(node, end);
        creating = -1;
    }

    @Override
    public void children(int parent, int[] ids) {
        if (!enabled) return;
        childrenOf.put(parent, ids);
        childListsNow.add(parent);
        for (int i = 0; i < ids.length; i++) {
            parentOf.put(ids[i], parent);
            if (ids[i] == youBar && i + 1 < ids.length) youBarGroup = ids[i + 1];
        }
    }

    @Override
    public void inserted(int parent, int[] ids) {
        if (!enabled) return;
        for (int id : ids) parentOf.put(id, parent);
        // The guest's list is not the whole list any more, so it is not ours to send back.
        childrenOf.remove(parent);
    }

    @Override
    public void deleted(int[] ids) {
        if (!enabled) return;
        for (int id : ids) {
            deletedNow.add(id);
            types.remove(id);
            parentOf.remove(id);
            childrenOf.remove(id);
            colours.remove(id);
            radii.remove(id);
            borders.remove(id);
            paddings.remove(id);
            gapped.remove(id);
            uris.remove(id);
            typed.remove(id);
            composers.remove(id);
            attachments.remove(id);
        }
    }

    @Override
    public void end(Batch batch) {
        if (!enabled) return;
        try {
            if (youBar >= 0 && createdProps.containsKey(youBar)) template = snapshot(youBar, batch.bytes());
            Map<Integer, Box> found = findBoxes();
            OpWriter ops = new OpWriter();
            Prepared current = state;
            Config config = current == null ? null : current.config;
            String avatarUri = config != null && config.showAvatar ? source("/avatars/", false) : null;
            String statusUri = source("res://rn_status_", true);
            String decorationUri = decoration();
            for (Iterator<Map.Entry<Integer, Avatar>> it = avatars.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Integer, Avatar> entry = it.next();
                Box box = found.get(entry.getKey());
                Avatar avatar = entry.getValue();
                boolean parentGone = deletedNow.contains(avatar.parent) || deletedNow.contains(entry.getKey());
                if (parentGone || box == null || avatarUri == null) {
                    remove(avatar, parentGone, ops);
                    it.remove();
                }
            }
            if (avatarUri != null) {
                for (Map.Entry<Integer, Box> entry : found.entrySet()) {
                    Avatar avatar = avatars.get(entry.getKey());
                    if (avatar == null) avatar = inject(entry.getKey(), entry.getValue(), avatarUri, decorationUri, statusUri, config, ops);
                    else maintain(avatar, entry.getValue(), avatarUri, decorationUri, statusUri, config, ops);
                }
            }
            hasAvatars = !avatars.isEmpty();
            if (!ops.isEmpty()) batch.append(ops);
        } catch (RuntimeException error) {
            diagnostics.error("chatbox avatar", error);
        } finally {
            createdProps.clear();
            createdEnd.clear();
            childListsNow.clear();
            deletedNow.clear();
            paddedNow.clear();
            creating = -1;
        }
    }

    /** The chat boxes in the tree, each with its composer and row. */
    private Map<Integer, Box> findBoxes() {
        Map<Integer, Box> found = new ConcurrentHashMap<>();
        for (int composer : composers) {
            Integer node = parentOf.get(composer);
            for (int depth = 0; node != null && depth < 16; depth++) {
                Double radius = radii.get(node);
                Integer colour = colours.get(node);
                if (radius != null && radius > 0 && colour != null) {
                    found.put(node, new Box(colour, radius.floatValue(), borders.getOrDefault(node, 0.0).floatValue(), composer));
                    break;
                }
                node = parentOf.get(node);
            }
        }
        for (int attachment : attachments) {
            Integer row = parentOf.get(attachment);
            for (int depth = 0; row != null && depth < 8 && !(paddings.containsKey(row) && gapped.contains(row)); depth++) row = parentOf.get(row);
            if (row == null || !paddings.containsKey(row)) continue;
            Integer node = row;
            for (int depth = 0; node != null && depth < 16; depth++) {
                Box box = found.get(node);
                if (box != null) {
                    box.row = row;
                    break;
                }
                node = parentOf.get(node);
            }
        }
        boxes = found;
        return found;
    }

    /** The You bar's avatar-group image whose uri starts or contains {@code part}: its picture or its status dot. */
    private String source(String part, boolean prefix) {
        if (youBarGroup < 0) return null;
        List<Integer> queue = new ArrayList<>();
        queue.add(youBarGroup);
        for (int i = 0; i < queue.size() && i < 40; i++) {
            int node = queue.get(i);
            String uri = uris.get(node);
            if (uri != null && (prefix ? uri.startsWith(part) : uri.contains(part))) return uri;
            int[] children = childrenOf.get(node);
            if (children != null) for (int child : children) queue.add(child);
        }
        return null;
    }

    /** The You bar's avatar decoration: the avatar group's one remote image that is not the avatar itself. */
    private String decoration() {
        if (youBarGroup < 0) return null;
        List<Integer> queue = new ArrayList<>();
        queue.add(youBarGroup);
        for (int i = 0; i < queue.size() && i < 40; i++) {
            int node = queue.get(i);
            String uri = uris.get(node);
            if (uri != null && uri.startsWith("https://") && !uri.contains("/avatars/")) return uri;
            int[] children = childrenOf.get(node);
            if (children != null) for (int child : children) queue.add(child);
        }
        return null;
    }

    /** Copies the props the avatar takes from the You bar's button, from the batch that created it. */
    private Props snapshot(int node, byte[] bytes) {
        List<int[]> list = createdProps.get(node);
        Props copy = new Props();
        for (int i = 0; i < list.size(); i++) {
            int[] prop = list.get(i);
            int end = i + 1 < list.size() ? list.get(i + 1)[2] - 3 : createdEnd.getOrDefault(node, -1);
            if (end < 0) return template;
            for (int key : copiedProps) if (key >= 0 && prop[0] == key) copy.copy(bytes, prop[0], prop[1], prop[2], end);
        }
        return copy;
    }

    private Avatar inject(int box, Box found, String avatarUri, String decorationUri, String statusUri, Config config, OpWriter ops) {
        Integer parent = parentOf.get(box);
        int[] guest = parent == null ? null : childrenOf.get(parent);
        float[] padding = found.row < 0 ? null : paddings.get(found.row);
        if (template == null || parent == null || guest == null || padding == null || !"stack".equals(types.get(parent))) return null;
        boolean listed = false;
        for (int id : guest) listed |= id == box;
        if (!listed || nextId > LAST_ID - 8) return null;
        Avatar avatar = new Avatar(parent, found.row);
        avatar.root = nextId++;
        avatar.image = nextId++;
        avatar.decoration = nextId++;
        avatar.status = nextId++;
        avatar.statusImage = nextId++;
        avatar.owned = new int[] {avatar.root, avatar.image, avatar.decoration, avatar.status, avatar.statusImage};
        avatar.uri = avatarUri;
        avatar.decorationUri = decorationUri == null ? "" : decorationUri;
        avatar.statusUri = statusUri == null ? "" : statusUri;
        avatar.collapsed = collapsed(found, config);
        avatar.statusShown = config.showStatus && statusUri != null;

        Props root = new Props().setTrue(absoluteProp).setTrue(paddingBoxProp).setString(gravityProp, "bottom-start")
                .setRect(marginProp, LEFT, 0, 0, BOTTOM).setDouble(widthProp, SIZE).setDouble(heightProp, SIZE)
                .setString(accessibilityId, "sabicord.chatbox.avatar").setString(accessibilityLabel, "Your avatar");
        for (int key : copiedProps) root.copyFrom(template, key);
        ops.create(avatar.root, "stack", root);
        ops.create(avatar.image, "image", new Props().setString(uriProp, avatarUri).setDouble(widthProp, SIZE)
                .setDouble(heightProp, SIZE).setDouble(radiusProp, 9999));
        float lift = -(DECORATION - SIZE) / 2;
        ops.create(avatar.decoration, "image", new Props().setTrue(absoluteProp).setTrue(paddingBoxProp).setString(gravityProp, "top-start")
                .setRect(marginProp, lift, lift, 0, 0).setString(uriProp, avatar.decorationUri.isEmpty() ? avatarUri : avatar.decorationUri)
                .setDouble(widthProp, DECORATION).setDouble(heightProp, DECORATION).setDouble(opacityProp, decorationUri == null ? 0 : 1));
        ops.create(avatar.status, "view", new Props().setString(directionProp, "row").setTrue(absoluteProp)
                .setTrue(paddingBoxProp).setString(gravityProp, "bottom-end").setRect(marginProp, 0, 0, 0, 0)
                .setDouble(widthProp, 18).setDouble(heightProp, 18).setString(alignProp, "center")
                .setString(justifyProp, "center").setDouble(opacityProp, avatar.statusShown ? 1 : 0));
        ops.create(avatar.statusImage, "image", new Props().setString(uriProp, avatar.statusUri.isEmpty() ? "res://rn_status_online" : avatar.statusUri)
                .setDouble(widthProp, 14).setDouble(heightProp, 14));
        ops.children(avatar.status, new int[] {avatar.statusImage});
        ops.children(avatar.root, new int[] {avatar.image, avatar.decoration, avatar.status});
        ops.children(parent, withOurs(guest, avatar.root));
        ops.update(avatar.row, new Props().setRect(paddingProp, padding[0] + (avatar.collapsed ? 0 : EXTRA), padding[1], padding[2], padding[3]));
        avatars.put(box, avatar);
        shown.put(avatar.root, new Shown(avatar.collapsed));
        return avatar;
    }

    /** Brings an avatar up to date: its picture, status, collapsed state, and its place after the guest redrew. */
    private void maintain(Avatar avatar, Box box, String avatarUri, String decorationUri, String statusUri, Config config, OpWriter ops) {
        int[] guest = childrenOf.get(avatar.parent);
        if (guest != null && childListsNow.contains(avatar.parent)) ops.children(avatar.parent, withOurs(guest, avatar.root));
        if (!avatarUri.equals(avatar.uri)) {
            avatar.uri = avatarUri;
            ops.update(avatar.image, new Props().setString(uriProp, avatarUri));
        }
        String decoration = decorationUri == null ? "" : decorationUri;
        if (!decoration.equals(avatar.decorationUri)) {
            avatar.decorationUri = decoration;
            Props change = new Props().setDouble(opacityProp, decoration.isEmpty() ? 0 : 1);
            if (!decoration.isEmpty()) change.setString(uriProp, decoration);
            ops.update(avatar.decoration, change);
        }
        if (statusUri != null && !statusUri.equals(avatar.statusUri)) {
            avatar.statusUri = statusUri;
            ops.update(avatar.statusImage, new Props().setString(uriProp, statusUri));
        }
        boolean showStatus = config.showStatus && statusUri != null;
        if (showStatus != avatar.statusShown) {
            avatar.statusShown = showStatus;
            ops.update(avatar.status, new Props().setDouble(opacityProp, showStatus ? 1 : 0));
        }
        boolean collapsed = collapsed(box, config);
        float[] padding = paddings.get(avatar.row);
        if (collapsed != avatar.collapsed || (paddedNow.contains(avatar.row) && padding != null)) {
            boolean changed = collapsed != avatar.collapsed;
            avatar.collapsed = collapsed;
            if (padding != null) {
                ops.update(avatar.row, new Props().setRect(paddingProp, padding[0] + (collapsed ? 0 : EXTRA), padding[1], padding[2], padding[3]));
            }
            // The avatar itself is not resized: the host fades it, and slides what the padding moved (see animate).
            if (changed) {
                shown.put(avatar.root, new Shown(collapsed));
                moves.add(new Move(avatar.root, collapsed, sliding(avatar.row)));
            }
        }
    }

    /** Takes the avatar away: the parent's list as the guest sent it, the row's padding as it was, our nodes deleted. */
    private void remove(Avatar avatar, boolean parentGone, OpWriter ops) {
        if (!parentGone) {
            int[] guest = childrenOf.get(avatar.parent);
            float[] padding = paddings.get(avatar.row);
            if (guest != null) ops.children(avatar.parent, guest);
            if (padding != null) ops.update(avatar.row, new Props().setRect(paddingProp, padding[0], padding[1], padding[2], padding[3]));
        }
        ops.delete(avatar.owned);
        shown.remove(avatar.root);
    }

    /** The views at the left of the row's first group, which shift when the row's left padding changes. */
    private int[] sliding(int row) {
        int[] groups = childrenOf.get(row);
        int[] items = groups == null || groups.length == 0 ? null : childrenOf.get(groups[0]);
        return items == null || items.length < 2 ? new int[0] : java.util.Arrays.copyOf(items, items.length - 1);
    }

    private boolean collapsed(Box box, Config config) {
        return config.collapseWhileTyping && Boolean.TRUE.equals(typed.get(box.composer));
    }

    private static int[] withOurs(int[] guest, int ours) {
        int[] all = new int[guest.length + 1];
        System.arraycopy(guest, 0, all, 0, guest.length);
        all[guest.length] = ours;
        return all;
    }

    // ---- the host's views (main thread) ---------------------------------------------------------------------------

    /** After the host applied a batch: make sure every chat box shows what the plugin asked for. */
    public void apply(HostViews hostViews) {
        views = hostViews;
        if (Looper.myLooper() == Looper.getMainLooper()) refresh();
        else main.post(this::refresh);
    }

    private void refresh() {
        HostViews hostViews = views;
        if (hostViews == null) return;
        for (Move move; (move = moves.poll()) != null; ) animate(hostViews, move);
        for (Map.Entry<Integer, Shown> entry : shown.entrySet()) settle(hostViews, entry.getKey(), entry.getValue().collapsed);
        for (Map.Entry<Integer, Box> entry : boxes.entrySet()) {
            View view = hostViews.get(entry.getKey());
            if (view != null) show(view, entry.getValue());
        }
    }

    /**
     * Fades the avatar out or back, and slides the views the row's padding just moved from where they were to where
     * they are. The guest has already applied the new padding; each view starts offset by the change and animates to
     * zero, so nothing jumps. Without an animation configured the change simply shows.
     */
    private void animate(HostViews hostViews, Move move) {
        Prepared current = state;
        int duration = current == null ? 0 : current.config.animationMs;
        View avatar = hostViews.get(move.root);
        if (avatar == null || duration == 0) return;
        Interpolator interpolator = interpolator(current.config.easing);
        float offset = EXTRA * avatar.getResources().getDisplayMetrics().density;
        float scale = move.collapsing ? 0.6f : 1f;
        animating.add(move.root);
        avatar.animate().cancel();
        avatar.setVisibility(View.VISIBLE);
        if (!move.collapsing) {
            avatar.setAlpha(0f);
            avatar.setScaleX(0.6f);
            avatar.setScaleY(0.6f);
        }
        avatar.animate().alpha(move.collapsing ? 0f : 1f).scaleX(scale).scaleY(scale).setDuration(duration)
                .setInterpolator(interpolator).withEndAction(() -> {
                    animating.remove(move.root);
                    Shown now = shown.get(move.root);
                    if (now != null) settle(hostViews, move.root, now.collapsed);
                }).start();
        for (int id : move.sliding) {
            View slider = hostViews.get(id);
            if (slider == null) continue;
            slider.animate().cancel();
            slider.setTranslationX(move.collapsing ? offset : -offset);
            slider.animate().translationX(0f).setDuration(duration).setInterpolator(interpolator).start();
        }
    }

    /** Puts an avatar's view in its resting state: shown, or faded out and out of reach of touches. */
    private void settle(HostViews hostViews, int root, boolean collapsed) {
        if (animating.contains(root)) return;
        View view = hostViews.get(root);
        if (view == null) return;
        float alpha = collapsed ? 0f : 1f, scale = collapsed ? 0.6f : 1f;
        if (view.getAlpha() != alpha) view.setAlpha(alpha);
        if (view.getScaleX() != scale) {
            view.setScaleX(scale);
            view.setScaleY(scale);
        }
        int visibility = collapsed ? View.INVISIBLE : View.VISIBLE;
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
    }

    private void show(View view, Box box) {
        Drawable current = view.getBackground();
        ChatboxPaint.Background ours = current instanceof ChatboxPaint.Background ? (ChatboxPaint.Background) current : null;
        Prepared wanted = state;
        boolean none = wanted == null || wanted.config.background.equals("none") || (wanted.config.background.equals("image") && wanted.bitmap == null);
        if (none) {
            if (ours != null) view.setBackground(ours.base);
            return;
        }
        if (ours != null && ours.art.matches(wanted.config, wanted.bitmap, box)) return;
        ChatboxPaint.Art art = new ChatboxPaint.Art(wanted.config, wanted.bitmap, box, view.getResources().getDisplayMetrics().density);
        if (ours == null) view.setBackground(new ChatboxPaint.Background(current, art));
        else ours.setArt(art);
    }
}
