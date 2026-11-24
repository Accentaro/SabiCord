package app.sabicord.settings;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/**
 * Lets the user place a picture in a frame of a given shape before it is used: drag to move, pinch to zoom, turn it a
 * quarter at a time. The frame is the shape of what the picture will fill (the chat box), so what is inside it is what
 * will show.
 */
final class ImageCropper {
    private static final float MAX_ZOOM = 8f;

    private ImageCropper() {}

    /**
     * Shows the cropper over the activity. {@code onDone} gets the part inside the frame, no larger than
     * {@code outWidth} x {@code outHeight} and exactly their shape; nothing is called when the user cancels.
     */
    static void show(Ui ui, Bitmap picture, int outWidth, int outHeight, Consumer<Bitmap> onDone) {
        Dialog dialog = new Dialog(ui.activity, android.R.style.Theme_DeviceDefault_NoActionBar);
        FrameLayout root = new FrameLayout(ui.activity);
        root.setBackgroundColor(0xff000000);
        root.setFitsSystemWindows(true);
        CropView crop = new CropView(ui.activity, picture, (float) outWidth / outHeight);
        root.addView(crop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView hint = ui.text("Drag to move, pinch to zoom", 13, ui.regular, 0xffcccccc);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        hintParams.topMargin = ui.dp(16);
        root.addView(hint, hintParams);

        LinearLayout bar = new LinearLayout(ui.activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(20));
        bar.addView(button(ui, "Cancel", false, dialog::dismiss), weight(ui));
        bar.addView(button(ui, "Rotate", false, crop::rotate), weight(ui));
        bar.addView(button(ui, "Done", true, () -> {
            dialog.dismiss();
            onDone.accept(crop.result(outWidth, outHeight));
        }), weight(ui));
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            window.setStatusBarColor(0xff000000);
            window.setNavigationBarColor(0xff000000);
        }
        dialog.show();
    }

    private static LinearLayout.LayoutParams weight(Ui ui) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        params.leftMargin = ui.dp(4);
        params.rightMargin = ui.dp(4);
        return params;
    }

    private static TextView button(Ui ui, String label, boolean primary, Runnable action) {
        TextView button = ui.text(label, 16, ui.bold, primary ? ui.onBrand : ui.strong);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, ui.dp(12), 0, ui.dp(12));
        button.setBackground(ui.rounded(primary ? ui.brand : ui.card, 10));
        button.setClipToOutline(true);
        ui.pressable(button, action);
        return button;
    }

    /** The picture under a frame, with drag and pinch. The picture always covers the frame. */
    private static final class CropView extends View {
        private final float aspect;
        private final Matrix matrix = new Matrix();
        private final RectF frame = new RectF();
        private final RectF shown = new RectF();
        private final Paint picturePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ScaleGestureDetector scaler;
        private Bitmap bitmap;
        private float lastX, lastY;
        private int pointer = -1;

        CropView(Context context, Bitmap bitmap, float aspect) {
            super(context);
            this.bitmap = bitmap;
            this.aspect = aspect;
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setColor(0xffffffff);
            scaler = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                    float current = scale(), cover = cover();
                    float factor = Math.max(cover, Math.min(cover * MAX_ZOOM, current * detector.getScaleFactor())) / current;
                    matrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                    keepCovering();
                    invalidate();
                    return true;
                }
            });
        }

        /** Turns the picture a quarter clockwise and starts again from a fitted view. */
        void rotate() {
            Matrix quarter = new Matrix();
            quarter.postRotate(90);
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), quarter, true);
            fit();
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            float margin = getResources().getDisplayMetrics().density * 20;
            float width = w - 2 * margin, height = width / aspect;
            if (height > h * 0.5f) {
                height = h * 0.5f;
                width = height * aspect;
            }
            frame.set((w - width) / 2, (h - height) / 2, (w + width) / 2, (h + height) / 2);
            linePaint.setStrokeWidth(getResources().getDisplayMetrics().density * 2);
            fit();
        }

        /** Centres the picture so it just covers the frame. */
        private void fit() {
            float scale = cover();
            matrix.setScale(scale, scale);
            matrix.postTranslate(frame.centerX() - bitmap.getWidth() * scale / 2, frame.centerY() - bitmap.getHeight() * scale / 2);
        }

        /** The scale at which the picture exactly covers the frame. */
        private float cover() {
            return Math.max(frame.width() / bitmap.getWidth(), frame.height() / bitmap.getHeight());
        }

        private float scale() {
            float[] values = new float[9];
            matrix.getValues(values);
            return values[Matrix.MSCALE_X];
        }

        /** Moves the picture back so no part of the frame is empty. */
        private void keepCovering() {
            shown.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
            matrix.mapRect(shown);
            float dx = shown.left > frame.left ? frame.left - shown.left : shown.right < frame.right ? frame.right - shown.right : 0;
            float dy = shown.top > frame.top ? frame.top - shown.top : shown.bottom < frame.bottom ? frame.bottom - shown.bottom : 0;
            matrix.postTranslate(dx, dy);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            scaler.onTouchEvent(event);
            if (scaler.isInProgress()) {
                pointer = -1;
                return true;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_POINTER_DOWN: {
                    int index = event.getActionMasked() == MotionEvent.ACTION_POINTER_UP ? (event.getActionIndex() == 0 ? 1 : 0) : event.getActionIndex();
                    pointer = event.getPointerId(index);
                    lastX = event.getX(index);
                    lastY = event.getY(index);
                    break;
                }
                case MotionEvent.ACTION_MOVE: {
                    int index = event.findPointerIndex(pointer);
                    if (index < 0) break;
                    matrix.postTranslate(event.getX(index) - lastX, event.getY(index) - lastY);
                    lastX = event.getX(index);
                    lastY = event.getY(index);
                    keepCovering();
                    invalidate();
                    break;
                }
                default: break;
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawBitmap(bitmap, matrix, picturePaint);
            canvas.save();
            canvas.clipOutRect(frame);
            canvas.drawColor(0xb3000000);
            canvas.restore();
            canvas.drawRect(frame, linePaint);
        }

        /** The part of the picture inside the frame, at most outWidth x outHeight and exactly the frame's shape. */
        Bitmap result(int outWidth, int outHeight) {
            Matrix inverse = new Matrix();
            matrix.invert(inverse);
            RectF source = new RectF(frame);
            inverse.mapRect(source);
            Rect part = new Rect(Math.max(0, Math.round(source.left)), Math.max(0, Math.round(source.top)),
                    Math.min(bitmap.getWidth(), Math.round(source.right)), Math.min(bitmap.getHeight(), Math.round(source.bottom)));
            if (part.width() < 1 || part.height() < 1) part.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
            Bitmap cut = Bitmap.createBitmap(bitmap, part.left, part.top, part.width(), part.height());
            int width = Math.min(outWidth, cut.getWidth());
            int height = Math.max(1, Math.round(width * (float) outHeight / outWidth));
            return width == cut.getWidth() && height == cut.getHeight() ? cut : Bitmap.createScaledBitmap(cut, width, height, true);
        }
    }
}
