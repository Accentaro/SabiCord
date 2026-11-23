package app.sabicord.plugins;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import app.sabicord.Diagnostics;

/**
 * Opens screens through Phoenix's own {@code discord://app/...} links (settings, a user's profile). Discord resolves
 * them itself, so nothing here touches the account's token.
 */
public final class DeepLink {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private DeepLink() {}

    /** Opens {@code discord://app/<path>} in Phoenix; false when the app context is not available. */
    public static boolean open(String path, Diagnostics diagnostics) {
        try {
            Context app = (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
            if (app == null) return false;
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("discord://app/" + path))
                    .setPackage(app.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            MAIN.post(() -> {
                try {
                    app.startActivity(intent);
                } catch (Throwable error) {
                    diagnostics.error("open " + path, error);
                }
            });
            return true;
        } catch (Throwable error) {
            diagnostics.error("open " + path, error);
            return false;
        }
    }
}
