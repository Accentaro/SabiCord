package app.sabicord.plugins;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;

import app.sabicord.theme.WallpaperFrame;

/** Drawing primitives for a decoration layered over a host view. */
final class DecorationDrawable {
    private DecorationDrawable() {}

    /** The image as a bitmap, blurred when asked; null when it cannot be read. */
    static Bitmap load(String path, float blur) {
        return blur(BitmapFactory.decodeFile(path), blur);
    }

    static Bitmap blur(Bitmap source, float blur) {
        if (source == null || blur <= 0) return source;
        // Blur a small copy: the blur is smooth, so nothing is lost, and it costs almost nothing.
        float scale = Math.min(1f, 160f / source.getWidth());
        Bitmap small = Bitmap.createScaledBitmap(source, Math.max(1, Math.round(source.getWidth() * scale)),
                Math.max(1, Math.round(source.getHeight() * scale)), true);
        return boxBlur(small, Math.max(1, Math.round(blur / 3)));
    }

    private static Bitmap boxBlur(Bitmap bitmap, int radius) {
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        int[] pixels = new int[width * height], scratch = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int pass = 0; pass < 2; pass++) {
            blurLine(pixels, scratch, width, height, radius, true);
            blurLine(scratch, pixels, width, height, radius, false);
        }
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        out.setPixels(pixels, 0, width, 0, 0, width, height);
        return out;
    }

    /** One pass of a box blur along rows (or columns), edges clamped. */
    private static void blurLine(int[] in, int[] out, int width, int height, int radius, boolean horizontal) {
        int lines = horizontal ? height : width, length = horizontal ? width : height;
        int window = radius * 2 + 1;
        for (int line = 0; line < lines; line++) {
            long a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int p = in[index(line, Math.max(0, Math.min(length - 1, i)), width, horizontal)];
                a += p >>> 24; r += (p >> 16) & 0xff; g += (p >> 8) & 0xff; b += p & 0xff;
            }
            for (int i = 0; i < length; i++) {
                out[index(line, i, width, horizontal)] = (int) (a / window) << 24 | (int) (r / window) << 16 | (int) (g / window) << 8 | (int) (b / window);
                int add = in[index(line, Math.min(length - 1, i + radius + 1), width, horizontal)];
                int drop = in[index(line, Math.max(0, i - radius), width, horizontal)];
                a += (add >>> 24) - (drop >>> 24);
                r += ((add >> 16) & 0xff) - ((drop >> 16) & 0xff);
                g += ((add >> 8) & 0xff) - ((drop >> 8) & 0xff);
                b += (add & 0xff) - (drop & 0xff);
            }
        }
    }

    private static int index(int line, int position, int width, boolean horizontal) {
        return horizontal ? line * width + position : position * width + line;
    }

    /** The host's own background with ours on top. */
    static final class Background extends LayerDrawable {
        final Drawable base;
        Art art;

        Background(Drawable base, Art art) {
            super(new Drawable[] {base == null ? new ColorDrawable(0) : base, art});
            this.base = base;
            this.art = art;
        }

        void setArt(Art art) {
            this.art = art;
            setDrawable(1, art);
            invalidateSelf();
        }
    }

    /**
     * An image or color inside the border, with the host background color at
     * the configured dim.
     */
    static final class Art extends Drawable {
        private final Decorate.Style style;
        private final Bitmap bitmap;
        private final int baseColor;
        private final float inset, radius;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path clip = new Path();
        private final Rect source = new Rect();
        private final RectF area = new RectF();
        private final View host;
        private final Integer wallpaperFloor;
        private final RectF frame = new RectF();

        Art(Decorate.Style style, Bitmap bitmap, int baseColor, float border, float cornerRadius,
                View host, Integer wallpaperFloor) {
            this.style = style;
            this.bitmap = bitmap;
            this.baseColor = baseColor;
            this.host = host;
            this.wallpaperFloor = wallpaperFloor;
            float density = host.getResources().getDisplayMetrics().density;
            inset = border * density;
            radius = Math.max(0, cornerRadius * density - inset);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            area.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset);
            clip.reset();
            clip.addRoundRect(area, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            if (style.color != null) {
                paint.setColor(style.color | 0xff000000);
                paint.setAlpha(Math.round(style.opacity * 255));
                canvas.drawRect(area, paint);
            } else if (bitmap != null) {
                int alpha = Math.round(style.opacity * 255);
                if (wallpaperFloor != null) {
                    if (alpha > 0) {
                        WallpaperFrame.place(bitmap, host, frame);
                        paint.setColor(wallpaperFloor | 0xff000000);
                        canvas.drawRect(area, paint);
                        paint.setAlpha(alpha);
                        canvas.drawBitmap(bitmap, null, frame, paint);
                    }
                } else {
                    cover(bitmap.getWidth(), bitmap.getHeight(), area.width(), area.height());
                    paint.setAlpha(alpha);
                    canvas.drawBitmap(bitmap, source, area, paint);
                }
            }
            if (style.dim > 0) {
                paint.setColor(baseColor | 0xff000000);
                paint.setAlpha(Math.round(Math.max(0, Math.min(1, style.dim)) * 255));
                canvas.drawRect(area, paint);
            }
            canvas.restore();
        }

        /** The part of the image that fills the area without stretching it. */
        private void cover(int width, int height, float areaWidth, float areaHeight) {
            float scale = Math.max(areaWidth / width, areaHeight / height);
            int cropWidth = Math.min(width, Math.round(areaWidth / scale)), cropHeight = Math.min(height, Math.round(areaHeight / scale));
            int left = (width - cropWidth) / 2, top = (height - cropHeight) / 2;
            source.set(left, top, left + cropWidth, top + cropHeight);
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(ColorFilter filter) {}

        @Override
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
