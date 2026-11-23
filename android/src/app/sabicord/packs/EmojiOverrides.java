package app.sabicord.packs;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import app.sabicord.Diagnostics;
import app.sabicord.themes.ThemePackage.EmojiPack;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Applies an emoji pack, as Valenced does. Phoenix draws Unicode emoji from Twemoji images in its assets
 * ({@code emoji-1f600.png}, read through {@link AssetManager}). A pack replaces them with its own images (named the
 * same way; the name without {@code fe0f} is tried too, since packs disagree on variation selectors), else draws the
 * emoji with its font into a cached PNG. Emoji the pack covers neither way keep Discord's image.
 */
public final class EmojiOverrides {
    /** Emoji drawn from a font are this many pixels square; Discord's images are 72. */
    private static final int FONT_EMOJI_SIZE = 128;
    private static final Pattern ASSET = Pattern.compile("emoji-([0-9a-f]+(?:-[0-9a-f]+)*)\\.png");

    private final File images;
    private final Paint paint;
    private final File cache;
    private final Diagnostics diagnostics;
    /** Asset name to override path, "" for none. */
    private final Map<String, String> resolved = new ConcurrentHashMap<>();

    public EmojiOverrides(EmojiPack pack, File cache, Diagnostics diagnostics) {
        this.images = pack.images;
        this.cache = cache;
        this.diagnostics = diagnostics;
        this.paint = pack.font == null ? null : paintOf(pack.font);
    }

    public void install() {
        XposedHelpers.findAndHookMethod(AssetManager.class, "open", String.class, int.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam call) {
                try {
                    File file = fileFor((String) call.args[0]);
                    if (file != null) call.setResult(new FileInputStream(file));
                } catch (Throwable error) {
                    diagnostics.error("emoji", error);
                }
            }
        });
        XposedHelpers.findAndHookMethod(AssetManager.class, "openFd", String.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam call) {
                try {
                    File file = fileFor((String) call.args[0]);
                    if (file == null) return;
                    ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                    call.setResult(new AssetFileDescriptor(descriptor, 0, file.length()));
                } catch (Throwable error) {
                    diagnostics.error("emoji", error);
                }
            }
        });
    }

    /** The pack's file for an asset path, or null to keep Discord's. */
    private File fileFor(String path) {
        if (path == null || !path.startsWith("emoji-")) return null;
        String cached = resolved.get(path);
        if (cached != null) return cached.isEmpty() ? null : new File(cached);
        File file = null;
        java.util.regex.Matcher match = ASSET.matcher(path);
        if (match.matches()) {
            String codepoints = match.group(1);
            file = image(codepoints);
            if (file == null && paint != null) file = drawn(codepoints);
        }
        resolved.put(path, file == null ? "" : file.getAbsolutePath());
        return file;
    }

    private File image(String codepoints) {
        if (images == null) return null;
        for (String name : names(codepoints)) {
            File file = new File(images, name);
            if (file.isFile()) return file;
        }
        return null;
    }

    private static List<String> names(String codepoints) {
        List<String> names = new ArrayList<>();
        names.add("emoji-" + codepoints + ".png");
        String plain = codepoints.replace("-fe0f", "").replace("fe0f-", "");
        if (!plain.equals(codepoints) && !plain.isEmpty()) names.add("emoji-" + plain + ".png");
        return names;
    }

    /** Draws the emoji with the pack's font into the cache, once. */
    private synchronized File drawn(String codepoints) {
        File file = new File(cache, codepoints + ".png");
        if (file.isFile()) return file;
        StringBuilder text = new StringBuilder();
        try {
            for (String hex : codepoints.split("-")) text.appendCodePoint(Integer.parseInt(hex, 16));
        } catch (RuntimeException notCodepoints) {
            return null;
        }
        if (!paint.hasGlyph(text.toString())) return null;
        Bitmap bitmap = Bitmap.createBitmap(FONT_EMOJI_SIZE, FONT_EMOJI_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Rect bounds = new Rect();
        paint.getTextBounds(text.toString(), 0, text.length(), bounds);
        float scale = Math.min(FONT_EMOJI_SIZE * 0.92f / Math.max(1, bounds.width()), FONT_EMOJI_SIZE * 0.92f / Math.max(1, bounds.height()));
        canvas.scale(scale, scale, FONT_EMOJI_SIZE / 2f, FONT_EMOJI_SIZE / 2f);
        canvas.drawText(text.toString(), FONT_EMOJI_SIZE / 2f - bounds.exactCenterX(), FONT_EMOJI_SIZE / 2f - bounds.exactCenterY(), paint);
        if (!cache.isDirectory() && !cache.mkdirs()) return null;
        try (FileOutputStream out = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (Exception e) {
            diagnostics.error("emoji draw", e);
            return null;
        } finally {
            bitmap.recycle();
        }
        return file;
    }

    /** {@code "system"} draws with the device's emoji font (Android picks it as the fallback for emoji). */
    private static Paint paintOf(String font) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(FONT_EMOJI_SIZE * 0.8f);
        paint.setTextAlign(Paint.Align.LEFT);
        if (!"system".equals(font)) paint.setTypeface(Typeface.createFromFile(font));
        return paint;
    }
}
