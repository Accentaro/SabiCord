package app.sabicord.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import app.sabicord.Diagnostics;
import app.sabicord.plugins.PluginRuntime;
import app.sabicord.theme.CompiledTheme;

/** Presents plugin-owned dialogs on the current Phoenix activity. */
public final class PluginPopups {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Popup> open = new HashMap<>();
    private WeakReference<Activity> foreground = new WeakReference<>(null);
    private final PluginRuntime runtime;
    private final Supplier<CompiledTheme> theme;
    private final Diagnostics diagnostics;

    private static final class Popup {
        final Dialog dialog;
        final int dismissal;

        Popup(Dialog dialog, int dismissal) {
            this.dialog = dialog;
            this.dismissal = dismissal;
        }
    }

    public PluginPopups(PluginRuntime runtime, Supplier<CompiledTheme> theme, Diagnostics diagnostics) {
        this.runtime = runtime;
        this.theme = theme;
        this.diagnostics = diagnostics;
    }

    public void bind(Activity activity) {
        foreground = new WeakReference<>(activity);
    }

    public void open(String owner, JSONObject request) {
        main.post(() -> {
            int dismissal = request.optInt("dismiss");
            Activity activity = foreground.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                runtime.callback(dismissal, null, null);
                return;
            }
            Popup previous = open.get(owner);
            if (previous != null) previous.dialog.dismiss();
            try {
                Dialog dialog;
                if ("confirm".equals(request.optString("kind"))) {
                    dialog = new AlertDialog.Builder(activity)
                            .setTitle(request.optString("title"))
                            .setMessage(request.optString("message"))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(request.optString("confirmLabel", "Confirm"),
                                    (ignored, button) -> runtime.callback(request.optInt("confirm"), null, null))
                            .create();
                } else {
                    Ui ui = new Ui(activity, theme.get());
                    LinearLayout content = new LinearLayout(activity);
                    content.setOrientation(LinearLayout.VERTICAL);
                    new PluginPage(ui, (callback, json) -> runtime.callback(callback, json, null))
                            .render(content, request.getJSONObject("content"));
                    dialog = ui.sheet(request.optString("title"), content);
                }
                dialog.show();
                Popup popup = new Popup(dialog, dismissal);
                open.put(owner, popup);
                dialog.setOnDismissListener(ignored -> {
                    open.remove(owner, popup);
                    runtime.callback(dismissal, null, null);
                });
            } catch (Exception error) {
                runtime.callback(dismissal, null, null);
                diagnostics.error("plugin popup", error);
            }
        });
    }

    public void close(String owner, int dismissal) {
        main.post(() -> {
            Popup popup = open.get(owner);
            if (popup != null && (dismissal == 0 || popup.dismissal == dismissal)) popup.dialog.dismiss();
        });
    }
}
