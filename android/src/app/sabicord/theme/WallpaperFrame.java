package app.sabicord.theme;

import android.graphics.Bitmap;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewParent;

/** Positions the window-wide center crop in a surface's local coordinates. */
public final class WallpaperFrame {
    private WallpaperFrame() {}

    public static void place(Bitmap image, View surface, RectF frame) {
        View root = surface.getRootView();
        float width = root.getWidth(), height = root.getHeight();
        float scale = Math.max(width / image.getWidth(), height / image.getHeight());
        float imageWidth = image.getWidth() * scale, imageHeight = image.getHeight() * scale;
        float left = (width - imageWidth) / 2;
        float top = (height - imageHeight) / 2;
        // Ignore transforms so a transition moves the surface and its wallpaper together.
        for (View current = surface; current != root; ) {
            left -= current.getLeft();
            top -= current.getTop();
            ViewParent parent = current.getParent();
            if (!(parent instanceof View)) break;
            current = (View) parent;
            left += current.getScrollX();
            top += current.getScrollY();
        }
        frame.set(left, top, left + imageWidth, top + imageHeight);
    }
}
