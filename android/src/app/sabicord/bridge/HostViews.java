package app.sabicord.bridge;

import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;

/**
 * Finds the Android view the host built for a node id. The host's UI manager is registered on {@code GuestHost} under
 * the name "UIManager" and keeps its views in a map from node id to view. Both are found by what they hold, not by
 * field name, so obfuscation changes between builds do not matter. Call from the main thread.
 */
public final class HostViews {
    private final Object guestHost;
    private Map<?, ?> views;

    public HostViews(Object guestHost) { this.guestHost = guestHost; }

    /** The view for {@code id}, or null when it does not exist (yet). */
    public View get(int id) {
        Map<?, ?> map = map();
        if (map == null) return null;
        Object view = map.get(id);
        return view instanceof View ? (View) view : null;
    }

    private Map<?, ?> map() {
        if (views != null) return views;
        Object uiManager = registered("UIManager");
        if (uiManager == null) return null;
        for (Field field : uiManager.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType())) continue;
            try {
                field.setAccessible(true);
                Map<?, ?> map = (Map<?, ?>) field.get(uiManager);
                if (map == null || map.isEmpty()) continue;
                Map.Entry<?, ?> entry = map.entrySet().iterator().next();
                if (entry.getKey() instanceof Integer && entry.getValue() instanceof View) {
                    views = map;
                    break;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Not the map we want.
            }
        }
        return views;
    }

    /** A module the host registered under {@code name}, found in whichever of its maps holds that key. */
    private Object registered(String name) {
        for (Field field : guestHost.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType())) continue;
            try {
                field.setAccessible(true);
                Map<?, ?> map = (Map<?, ?>) field.get(guestHost);
                Object value = map == null ? null : map.get(name);
                if (value != null) return value;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Not a registry map.
            }
        }
        return null;
    }
}
