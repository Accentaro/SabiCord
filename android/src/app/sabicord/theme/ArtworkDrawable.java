package app.sabicord.theme;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * A view background showing the part of a full-screen artwork that lies behind the view, so every surface painted
 * with it lines up into one picture. Layers, as in Valenced: an opaque floor, the artwork at the theme's opacity, then
 * the surface's own colour at the theme's dimming.
 *
 * The position comes from layout (left/top and scroll of each ancestor), not from transforms: a screen sliding in or
 * out carries its slice of the artwork with it, and the recorded drawing stays valid without redrawing every frame.
 */
final class ArtworkDrawable extends Drawable {
    final CompiledTheme theme;
    final int overlay;
    final Drawable original;
    private final Bitmap art;
    private final View host;
    private final Paint artPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint floorPaint = new Paint();
    private final Paint overlayPaint = new Paint();
    private final Matrix matrix = new Matrix();
    private final RectF frame = new RectF();
    private final BitmapShader shader;

    ArtworkDrawable(CompiledTheme theme, View host, Drawable original, int floor, int overlay) {
        this.theme = theme;
        this.art = theme.art;
        this.host = host;
        this.original = original;
        this.overlay = overlay;
        shader = new BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        artPaint.setShader(shader);
        artPaint.setAlpha((int) Math.round(Math.max(0, Math.min(1, theme.artOpacity)) * 255));
        floorPaint.setColor(floor);
        overlayPaint.setColor(overlay);
    }

    @Override
    public void draw(Canvas canvas) {
        WallpaperFrame.place(art, host, frame);
        matrix.setScale(frame.width() / art.getWidth(), frame.height() / art.getHeight());
        matrix.postTranslate(frame.left, frame.top);
        shader.setLocalMatrix(matrix);
        canvas.drawRect(getBounds(), floorPaint);
        canvas.drawRect(getBounds(), artPaint);
        if ((overlayPaint.getColor() >>> 24) > 0) canvas.drawRect(getBounds(), overlayPaint);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { artPaint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
