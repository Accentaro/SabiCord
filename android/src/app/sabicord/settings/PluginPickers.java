package app.sabicord.settings;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import app.sabicord.Diagnostics;
import app.sabicord.plugins.Pickers;
import app.sabicord.themes.Files;

/** The colour and image pickers plugins can open from their settings pages, drawn in Sabicord's look. */
final class PluginPickers implements Pickers {
    /** The longest side the cropper works on, in pixels; bigger photos are decoded smaller. */
    private static final int MAX_PICTURE = 1600;

    private final Ui ui;
    private final Diagnostics diagnostics;
    /** Draws the page again; the picked value reaches the plugin first, as both go through the plugin thread in order. */
    private final Runnable redraw;
    private final Handler main = new Handler(Looper.getMainLooper());

    PluginPickers(Ui ui, Diagnostics diagnostics, Runnable redraw) {
        this.redraw = redraw;
        this.ui = ui;
        this.diagnostics = diagnostics;
    }

    @Override
    public void colour(int initial, IntConsumer onPick) {
        main.post(() -> showColour(initial & 0xffffff, onPick));
    }

    /** Three sliders and a preview: no wheel to get wrong on a small screen, and exact values. */
    private void showColour(int initial, IntConsumer onPick) {
        LinearLayout body = new LinearLayout(ui.activity);
        body.setOrientation(LinearLayout.VERTICAL);
        View preview = new View(ui.activity);
        TextView hex = ui.text("", 14, ui.medium, ui.muted);
        hex.setGravity(Gravity.CENTER_HORIZONTAL);
        int[] rgb = {initial >> 16 & 0xff, initial >> 8 & 0xff, initial & 0xff};
        Runnable refresh = () -> {
            int colour = rgb[0] << 16 | rgb[1] << 8 | rgb[2];
            preview.setBackground(ui.outlined(colour | 0xff000000, ui.border, 12));
            hex.setText(String.format(Locale.ROOT, "#%06x", colour));
        };
        body.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(56)));
        body.addView(hex, ui.fill(8));
        String[] names = {"R", "G", "B"};
        for (int channel = 0; channel < 3; channel++) {
            int index = channel;
            LinearLayout row = new LinearLayout(ui.activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(ui.text(names[channel], 14, ui.medium, ui.muted), new LinearLayout.LayoutParams(ui.dp(20), ViewGroup.LayoutParams.WRAP_CONTENT));
            SeekBar bar = new SeekBar(ui.activity);
            bar.setMax(255);
            bar.setProgress(rgb[channel]);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.brand));
            bar.setThumbTintList(android.content.res.ColorStateList.valueOf(ui.brand));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    rgb[index] = progress;
                    refresh.run();
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            row.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            body.addView(row, ui.fill(4));
        }
        refresh.run();
        Dialog sheet = ui.sheet("Colour", body);
        TextView done = ui.text("Done", 16, ui.bold, ui.onBrand);
        done.setGravity(Gravity.CENTER);
        done.setPadding(0, ui.dp(12), 0, ui.dp(12));
        done.setBackground(ui.rounded(ui.brand, 10));
        done.setClipToOutline(true);
        ui.pressable(done, () -> {
            sheet.dismiss();
            onPick.accept(rgb[0] << 16 | rgb[1] << 8 | rgb[2]);
            redraw.run();
        });
        body.addView(done, ui.fill(16));
        sheet.show();
    }

    @Override
    public void image(File directory, int maxWidth, int maxHeight, Consumer<String> onPick) {
        main.post(() -> {
            try {
                FilePicker.openImage(ui.activity, uri -> new Thread(() -> {
                    Bitmap picture = decode(uri);
                    if (picture == null) return;
                    // The user places the picture in the shape it will fill, then it is saved.
                    main.post(() -> ImageCropper.show(ui, picture, maxWidth, maxHeight,
                            cropped -> new Thread(() -> write(cropped, directory, onPick), "sabicord-image").start()));
                }, "sabicord-image").start());
            } catch (Exception e) {
                diagnostics.error("image picker", e);
            }
        });
    }

    /** The picked picture, upright and no larger than a screen or two: it may be a huge photo, and stays the user's own. */
    private Bitmap decode(Uri uri) {
        try (InputStream in = ui.activity.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.IOException("the image could not be opened");
            byte[] data = Files.read(in);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= MAX_PICTURE) options.inSampleSize *= 2;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap == null) throw new java.io.IOException("not an image");
            Matrix matrix = new Matrix();
            switch (new ExifInterface(new ByteArrayInputStream(data)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                case ExifInterface.ORIENTATION_ROTATE_90: matrix.postRotate(90); break;
                case ExifInterface.ORIENTATION_ROTATE_180: matrix.postRotate(180); break;
                case ExifInterface.ORIENTATION_ROTATE_270: matrix.postRotate(270); break;
                default: return bitmap;
            }
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        } catch (Exception e) {
            diagnostics.error("image picker", e);
            return null;
        }
    }

    private void write(Bitmap picture, File directory, Consumer<String> onPick) {
        try {
            directory.mkdirs();
            // A JPEG cannot hold transparency, and saving one flattens translucent pixels into dull colours. Images
            // with an alpha channel stay PNGs, so what is see-through shows what is behind it.
            boolean transparent = picture.hasAlpha();
            File out = new File(directory, "image-" + System.currentTimeMillis() + (transparent ? ".png" : ".jpg"));
            try (FileOutputStream stream = new FileOutputStream(out)) {
                picture.compress(transparent ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 90, stream);
            }
            onPick.accept(out.getPath());
            redraw.run();
        } catch (Exception e) {
            diagnostics.error("image picker", e);
        }
    }
}
