package app.sabicord.plugins;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import app.sabicord.Diagnostics;

/**
 * Opens screens through Phoenix's own {@code discord://app/...} links (settings, a user's profile). Discord resolves
 * them itself, so nothing here touches the account's token.
 */
public final class DeepLink {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private DeepLink() {}

    private static Context context() throws ReflectiveOperationException {
        return (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
    }

    /** Opens {@code discord://app/<path>} in Phoenix; false when the app context is not available. */
    public static boolean open(String path, Diagnostics diagnostics) {
        try {
            Context app = context();
            if (app == null) return false;
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("discord://app/" + path))
                    .setPackage(app.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            MAIN.post(() -> {
                try {
                    app.startActivity(intent);
                } catch (Throwable error) {
                    diagnostics.error("open deep link", error);
                }
            });
            return true;
        } catch (Throwable error) {
            diagnostics.error("open deep link", error);
            return false;
        }
    }

    static void toast(String text) throws ReflectiveOperationException {
        Context app = context();
        if (app != null) MAIN.post(() -> Toast.makeText(app, text, Toast.LENGTH_SHORT).show());
    }

    static boolean notifyPlugin(String owner, String title, String text) throws ReflectiveOperationException {
        Context app = context();
        NotificationManager manager = app == null ? null : app.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        String channelId = "sabicord.plugins";
        manager.createNotificationChannel(new NotificationChannel(channelId, "Sabicord plugins", NotificationManager.IMPORTANCE_DEFAULT));
        if (manager.getNotificationChannel(channelId).getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        Notification notification = new Notification.Builder(app, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .build();
        manager.notify("sabicord.plugin:" + owner, 0, notification);
        return true;
    }

    static void cancelPluginNotification(String owner) throws ReflectiveOperationException {
        Context app = context();
        NotificationManager manager = app == null ? null : app.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel("sabicord.plugin:" + owner, 0);
    }

    static String clipboard() throws ReflectiveOperationException {
        Context app = context();
        ClipboardManager manager = app == null ? null : app.getSystemService(ClipboardManager.class);
        ClipData clip = manager == null ? null : manager.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0 || clip.getItemAt(0).getText() == null) return null;
        return clip.getItemAt(0).getText().toString();
    }

    static void clipboard(String text) throws ReflectiveOperationException {
        Context app = context();
        ClipboardManager manager = app == null ? null : app.getSystemService(ClipboardManager.class);
        if (manager != null) manager.setPrimaryClip(ClipData.newPlainText("Sabicord", text));
    }
}
