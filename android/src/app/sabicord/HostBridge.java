package app.sabicord;

import de.robv.android.xposed.XposedHelpers;

/** The Java side of the guest bridge, which Discord moves between packages as the client changes. */
public final class HostBridge {
    /** Newest first: 358207 moved both classes from {@code nativeapp.bridge} into {@code nativeapp.leyline.bridge}. */
    private static final String[] PACKAGES = {
        "com.discord.nativeapp.leyline.bridge.",
        "com.discord.nativeapp.bridge.",
    };

    private HostBridge() {}

    public static Class<?> find(String name, ClassLoader loader) {
        Throwable missing = null;
        for (String pkg : PACKAGES) {
            try {
                return XposedHelpers.findClass(pkg + name, loader);
            } catch (Throwable error) {
                missing = error;
            }
        }
        throw new IllegalStateException(name + " is not in this client", missing);
    }
}
