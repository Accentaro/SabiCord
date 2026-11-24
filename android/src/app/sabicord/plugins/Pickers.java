package app.sabicord.plugins;

import java.io.File;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** The dialogs plugins can open: Sabicord's settings pages implement them, as they own the activity. */
public interface Pickers {
    /** Opens the colour picker on {@code initial} (0xRRGGBB); calls back with the colour chosen. */
    void colour(int initial, IntConsumer onPick);

    /**
     * Opens the gallery, then a cropper in the shape of {@code maxWidth} x {@code maxHeight}; calls back with the path of
     * the cropped copy saved in {@code directory}, no larger than that. Nothing is called when the user backs out.
     */
    void image(File directory, int maxWidth, int maxHeight, Consumer<String> onPick);
}
