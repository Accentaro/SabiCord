package app.sabicord.bridge;

import android.graphics.Outline;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Shares the card's native outline with the backing stack where Phoenix draws the nameplate. */
public final class YouBarOutline {
    private final NodeTree tree;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean pending = new AtomicBoolean();
    private final Map<View, CardOutline> outlines = new HashMap<>();

    public YouBarOutline(NodeTree tree) { this.tree = tree; }

    public void apply(HostViews views) {
        if (!pending.compareAndSet(false, true)) return;
        main.post(() -> {
            pending.set(false);
            refresh(views);
        });
    }

    private void refresh(HostViews views) {
        synchronized (tree) {
            outlines.entrySet().removeIf(entry -> {
                CardOutline outline = entry.getValue();
                if (outline.card.getParent() == entry.getKey() && views.get(outline.id) == outline.card) return false;
                outline.remove(entry.getKey());
                return true;
            });
            for (NodeTree.Node node : tree.find("you-bar-card")) {
                View card = views.get(node.id);
                View backing = views.get(node.parent);
                if (!(backing instanceof ViewGroup) || card == null || card.getParent() != backing) continue;
                // Only the backing stack is clipped. The profile and notification controls are siblings of it.
                if (!outlines.containsKey(backing)) {
                    outlines.put(backing, new CardOutline(node.id, card, backing));
                }
            }
        }
    }

    private static final class CardOutline extends ViewOutlineProvider {
        private final int id;
        private final View card;
        private final ViewOutlineProvider original;
        private final boolean originallyClipped;
        private final View.OnLayoutChangeListener layout;

        CardOutline(int id, View card, View backing) {
            this.id = id;
            this.card = card;
            original = backing.getOutlineProvider();
            originallyClipped = backing.getClipToOutline();
            layout = (view, l, t, r, b, ol, ot, or, ob) -> backing.invalidateOutline();
            card.addOnLayoutChangeListener(layout);
            backing.setOutlineProvider(this);
            backing.setClipToOutline(true);
        }

        @Override
        public void getOutline(View view, Outline outline) {
            ViewOutlineProvider provider = card.getOutlineProvider();
            if (provider != null && card.getParent() == view) {
                provider.getOutline(card, outline);
                outline.offset(card.getLeft(), card.getTop());
            }
        }

        void remove(View backing) {
            card.removeOnLayoutChangeListener(layout);
            if (backing.getOutlineProvider() == this) {
                backing.setClipToOutline(originallyClipped);
                backing.setOutlineProvider(original);
            }
        }
    }
}
