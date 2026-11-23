package app.sabicord.settings;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Opens Android's document picker from Discord's activity and takes the result. The activity's
 * {@code onActivityResult} is a framework method, so its name survives obfuscation; our request code is handled there
 * and never reaches Discord.
 */
final class FilePicker {
    private static final int REQUEST = 0x5ab1;
    private static final Set<Class<?>> hooked = new HashSet<>();
    private static Consumer<Uri> pending;

    private FilePicker() {}

    /** Themes and plugins: JSON or ZIP files. */
    static void open(Activity activity, Consumer<Uri> onPicked) throws Exception {
        open(activity, new String[] {"application/json", "application/zip", "text/plain", "application/octet-stream"}, onPicked);
    }

    static void openImage(Activity activity, Consumer<Uri> onPicked) throws Exception {
        open(activity, new String[] {"image/*"}, onPicked);
    }

    private static void open(Activity activity, String[] mimeTypes, Consumer<Uri> onPicked) throws Exception {
        hook(activity.getClass());
        pending = onPicked;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
        activity.startActivityForResult(intent, REQUEST);
    }

    private static void hook(Class<?> type) throws NoSuchMethodException {
        synchronized (hooked) {
            if (!hooked.add(type)) return;
        }
        Method method = declared(type);
        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if ((Integer) param.args[0] != REQUEST) return;
                param.setResult(null);
                Consumer<Uri> callback = pending;
                pending = null;
                Intent data = (Intent) param.args[2];
                if (callback != null && (Integer) param.args[1] == Activity.RESULT_OK && data != null && data.getData() != null) {
                    callback.accept(data.getData());
                }
            }
        });
    }

    /** The most-derived declaration, so the hook runs before any override that might swallow the result. */
    private static Method declared(Class<?> type) throws NoSuchMethodException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredMethod("onActivityResult", int.class, int.class, Intent.class);
            } catch (NoSuchMethodException ignored) {
                // Declared further up.
            }
        }
        throw new NoSuchMethodException("onActivityResult");
    }
}
