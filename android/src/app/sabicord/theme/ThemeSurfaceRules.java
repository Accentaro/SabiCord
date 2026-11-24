package app.sabicord.theme;

import android.graphics.Bitmap;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.TreeSelector;
import app.sabicord.plugins.Decorate;
import app.sabicord.plugins.Rules;
import app.sabicord.themes.ThemeDefinition;
import app.sabicord.themes.ThemePackage;

/** Applies compiled theme styles through the same selectors and rule engine as plugins. */
public final class ThemeSurfaceRules {
    private static final String OWNER = "@theme";
    private static final Map<String, TreeSelector> TARGETS = targets();

    static final class Style {
        final JSONObject props, decoration;
        final String image;

        Style(JSONObject props, JSONObject decoration, String image) {
            this.props = props;
            this.decoration = decoration;
            this.image = image;
        }
    }

    private final Rules rules;
    private final Decorate decorate;
    private final Diagnostics diagnostics;
    private final List<Runnable> cleanup = new ArrayList<>();
    private CompiledTheme active = CompiledTheme.NONE;

    public ThemeSurfaceRules(Rules rules, Decorate decorate, Diagnostics diagnostics) {
        this.rules = rules;
        this.decorate = decorate;
        this.diagnostics = diagnostics;
    }

    public void select(CompiledTheme next, ThemeDefinition definition, File directory, Bitmap artwork) {
        if (active == next) return;
        active = next;
        for (Runnable remove : cleanup) remove.run();
        cleanup.clear();
        if (definition != null) {
            ThemeDefinition.Background background = definition.background;
            if (background != null && background.scoped() && artwork != null) addArtwork(background, artwork);
            for (Map.Entry<String, Style> entry : next.surfaceRules.entrySet()) {
                TreeSelector target = TARGETS.get(entry.getKey());
                Style style = entry.getValue();
                if (style.props.length() > 0) {
                    int id = rules.register(OWNER, target, "patch", style.props, null);
                    cleanup.add(() -> rules.remove(OWNER, id));
                }
                if (style.decoration == null) continue;
                try {
                    File image = style.image.isEmpty() ? null : ThemePackage.resolve(directory, style.image);
                    if (image != null && !image.isFile()) {
                        diagnostics.info("Theme surface image missing for " + entry.getKey());
                        continue;
                    }
                    int id = decorate.add(OWNER, target, style.decoration, image);
                    cleanup.add(() -> decorate.remove(OWNER, id));
                } catch (Exception error) {
                    diagnostics.info("Theme surface decoration unavailable for " + entry.getKey());
                }
            }
        }
        rules.refresh();
    }

    private void addArtwork(ThemeDefinition.Background background, Bitmap artwork) {
        Set<String> placement = new LinkedHashSet<>();
        JSONObject areas = background.areas;
        if (areas != null) {
            if (areas.optBoolean("serverlist")) placement.add("GuildBar");
            if (areas.optBoolean("chat")) Collections.addAll(placement, "ChatBody", "ChatInput", "ChatHeader");
            if (areas.optBoolean("settings")) placement.add("Settings");
        }
        JSONObject surfaces = background.surfaces;
        if (surfaces != null) for (Iterator<String> it = surfaces.keys(); it.hasNext(); ) {
            String name = it.next();
            if (surfaces.optBoolean(name)) placement.add(name);
            else placement.remove(name);
        }
        for (String name : placement) {
            TreeSelector target = TARGETS.get(name);
            if (target == null) continue;
            int id = decorate.addArtwork(OWNER, target, artwork, background.opacity,
                    background.dimming == null ? 0 : background.dimming);
            cleanup.add(() -> decorate.remove(OWNER, id));
        }
    }

    static Map<String, Style> compile(JSONObject declarations, Map<String, Long> tokens) {
        if (declarations == null) return Collections.emptyMap();
        Map<String, Style> styles = new LinkedHashMap<>();
        for (Iterator<String> it = declarations.keys(); it.hasNext(); ) {
            String name = it.next();
            JSONObject config = declarations.optJSONObject(name);
            if (config == null || !TARGETS.containsKey(name)) continue;
            try {
                JSONObject patch = new JSONObject();
                for (String property : new String[] {"radius", "borderWidth", "opacity"}) {
                    Object value = config.opt(property);
                    if (value instanceof Number) patch.put(property, value);
                }
                for (String property : new String[] {"background", "color", "borderColor"}) {
                    Long color = color(config.opt(property), tokens);
                    if (color != null) patch.put(property, new JSONObject().put("$argb", color));
                }
                JSONObject decoration = config.optJSONObject("decorate");
                JSONObject options = null;
                String image = "";
                if (decoration != null) {
                    image = decoration.optString("image", "");
                    Long color = color(decoration.opt("color"), tokens);
                    options = new JSONObject().put("dim", decoration.optDouble("dim", 0))
                            .put("blur", decoration.optDouble("blur", 0)).put("opacity", decoration.optDouble("opacity", 1));
                    if (patch.has("radius")) options.put("radius", patch.opt("radius"));
                    if (color != null) options.put("color", color.intValue());
                }
                styles.put(name, new Style(patch, options, image));
            } catch (JSONException ignored) {
                // An invalid surface style leaves the compiled palette available.
            }
        }
        return styles;
    }

    private static Long color(Object value, Map<String, Long> tokens) {
        if (value instanceof Number) {
            long color = ((Number) value).longValue() & 0xffffffffL;
            return color <= 0xffffffL ? color | 0xff000000L : color;
        }
        if (!(value instanceof String)) return null;
        String name = (String) value;
        return name.startsWith("#") ? Colors.parse(name) : tokens.get(name);
    }

    private static Map<String, TreeSelector> targets() {
        try {
            JSONObject catalog = new JSONObject(SurfaceCatalog.DATA).getJSONObject("surfaces");
            Map<String, TreeSelector> targets = new LinkedHashMap<>();
            for (Iterator<String> it = catalog.keys(); it.hasNext(); ) {
                String name = it.next();
                JSONObject anchor = catalog.getJSONObject(name).getJSONObject("match");
                Object selector = anchor.get("selector");
                JSONObject typed = selector instanceof JSONObject ? (JSONObject) selector : new JSONObject().put("id", selector);
                targets.put(name, new TreeSelector(typed.put("type", anchor.getString("type"))));
            }
            targets.put("ChatBody", new TreeSelector("chat-body"));
            return targets;
        } catch (JSONException error) {
            throw new IllegalStateException("compiled surface catalog unavailable", error);
        }
    }
}
