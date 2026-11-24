package app.sabicord.themes;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.sabicord.theme.Colors;

/**
 * A colour theme in Sabicord's own form, which is Valenced's {@code ThemeDefinition} with its colours already
 * evaluated: semantic colours per base, raw palette colours, an optional background, and optional Phoenix-only
 * colour rows. Every imported format becomes one of these. Colours are 0xAARRGGBB.
 */
public final class ThemeDefinition {
    public static final class Background {
        /** {@code http(s)://}, {@code data:}, or a path relative to the package directory. */
        public final String source;
        public final double opacity;
        /** Alpha of the surfaces over the image (Valenced's {@code dimming}); null keeps each surface's own alpha. */
        public final Double dimming;
        public final double blur;
        public final JSONObject areas, surfaces;

        public Background(String source, double opacity, Double dimming, double blur) {
            this(source, opacity, dimming, blur, null, null);
        }

        Background(String source, double opacity, Double dimming, double blur, JSONObject areas, JSONObject surfaces) {
            this.source = source;
            this.opacity = opacity;
            this.dimming = dimming;
            this.blur = blur;
            this.areas = areas;
            this.surfaces = surfaces;
        }

        public boolean scoped() { return (areas != null && areas.length() > 0) || (surfaces != null && surfaces.length() > 0); }

        Background withSource(String source) { return new Background(source, opacity, dimming, blur, areas, surfaces); }
    }

    public final String name;
    public final String description;
    public final List<String> authors;
    /** Base ("dark", "darker", "light", "midnight") to token to colour. Missing bases keep Discord's colours. */
    public final Map<String, Map<String, Long>> semantic;
    public final Map<String, Long> raw;
    public final Background background;
    /** Stock colour to theme colour, for colours no token explains (precompiled by tools/theme-pack.mjs). */
    public final Map<Long, Long> phoenixColors;
    /** Per role ("bg", "fg", "border"): stock colour to theme colour. Wins over everything else. */
    public final Map<String, Map<Long, Long>> phoenixRoles;
    public final JSONObject surfaceRules;

    public ThemeDefinition(String name, String description, List<String> authors,
                           Map<String, Map<String, Long>> semantic, Map<String, Long> raw, Background background,
                           Map<Long, Long> phoenixColors, Map<String, Map<Long, Long>> phoenixRoles) {
        this(name, description, authors, semantic, raw, background, phoenixColors, phoenixRoles, null);
    }

    private ThemeDefinition(String name, String description, List<String> authors,
                            Map<String, Map<String, Long>> semantic, Map<String, Long> raw, Background background,
                            Map<Long, Long> phoenixColors, Map<String, Map<Long, Long>> phoenixRoles, JSONObject surfaceRules) {
        this.name = name;
        this.description = description;
        this.authors = Collections.unmodifiableList(authors);
        this.semantic = semantic;
        this.raw = raw;
        this.background = background;
        this.phoenixColors = phoenixColors;
        this.phoenixRoles = phoenixRoles;
        this.surfaceRules = surfaceRules;
    }

    public ThemeDefinition withBackground(Background background) {
        return new ThemeDefinition(name, description, authors, semantic, raw, background, phoenixColors, phoenixRoles, surfaceRules);
    }

    // ---- Sabicord JSON --------------------------------------------------------------------------------------------

    /** Reads the Sabicord form (see api/themes.d.ts, {@code SabicordTheme}). */
    public static ThemeDefinition fromJson(JSONObject json) throws JSONException {
        JSONObject colors = json.optJSONObject("colors");
        Map<String, Map<String, Long>> semantic = new LinkedHashMap<>();
        Map<String, Long> raw = new LinkedHashMap<>();
        if (colors != null) {
            JSONObject bases = colors.optJSONObject("semantic");
            if (bases != null) {
                for (Iterator<String> it = bases.keys(); it.hasNext(); ) {
                    String base = it.next();
                    semantic.put(base, colourMap(bases.optJSONObject(base)));
                }
            }
            raw = colourMap(colors.optJSONObject("raw"));
        }
        JSONObject phoenix = json.optJSONObject("phoenix");
        Map<Long, Long> phoenixColors = new HashMap<>();
        Map<String, Map<Long, Long>> phoenixRoles = new HashMap<>();
        if (phoenix != null) {
            phoenixColors = pairMap(phoenix.optJSONObject("colors"));
            JSONObject roles = phoenix.optJSONObject("roles");
            if (roles != null) {
                for (Iterator<String> it = roles.keys(); it.hasNext(); ) {
                    String role = it.next();
                    phoenixRoles.put(role, pairMap(roles.optJSONObject(role)));
                }
            }
        }
        return new ThemeDefinition(json.optString("name", "Untitled theme"), json.optString("description", ""),
                authors(json.opt("authors")), semantic, raw, background(json.optJSONObject("background"), 0.7),
                phoenixColors, phoenixRoles, json.optJSONObject("surfaces"));
    }

    public JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("name", name);
        if (!description.isEmpty()) json.put("description", description);
        if (!authors.isEmpty()) json.put("authors", new JSONArray(authors));
        JSONObject bases = new JSONObject();
        for (Map.Entry<String, Map<String, Long>> base : semantic.entrySet()) {
            bases.put(base.getKey(), colourJson(base.getValue()));
        }
        json.put("colors", new JSONObject().put("semantic", bases).put("raw", colourJson(raw)));
        if (background != null) {
            JSONObject bg = new JSONObject().put("url", background.source).put("opacity", background.opacity);
            if (background.dimming != null) bg.put("dimming", background.dimming);
            if (background.blur > 0) bg.put("blur", background.blur);
            if (background.areas != null) bg.put("areas", background.areas);
            if (background.surfaces != null) bg.put("surfaces", background.surfaces);
            json.put("background", bg);
        }
        if (!phoenixColors.isEmpty() || !phoenixRoles.isEmpty()) {
            JSONObject roles = new JSONObject();
            for (Map.Entry<String, Map<Long, Long>> role : phoenixRoles.entrySet()) {
                roles.put(role.getKey(), pairJson(role.getValue()));
            }
            json.put("phoenix", new JSONObject().put("colors", pairJson(phoenixColors)).put("roles", roles));
        }
        if (surfaceRules != null) json.put("surfaces", surfaceRules);
        return json;
    }

    // ---- helpers shared with ThemeFormats -------------------------------------------------------------------------

    static List<String> authors(Object value) {
        List<String> authors = new ArrayList<>();
        if (value instanceof String) authors.add((String) value);
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                Object author = array.opt(i);
                if (author instanceof String) authors.add((String) author);
                else if (author instanceof JSONObject) authors.add(((JSONObject) author).optString("name", "?"));
            }
        }
        return authors;
    }

    /** Reads {@code url} (or Valenced's {@code path}), {@code opacity}/{@code alpha}, {@code dimming}, {@code blur}. */
    static Background background(JSONObject json, Double defaultDimming) {
        if (json == null) return null;
        String source = json.optString("url", json.optString("path", ""));
        if (source.isEmpty()) return null;
        double opacity = json.has("opacity") ? json.optDouble("opacity", 1) : json.optDouble("alpha", 1);
        Double dimming = json.has("dimming") ? json.optDouble("dimming") : defaultDimming;
        return new Background(source, opacity, dimming, json.optDouble("blur", 0),
                json.optJSONObject("areas"), json.optJSONObject("surfaces"));
    }

    static Map<String, Long> colourMap(JSONObject json) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (json == null) return map;
        for (Iterator<String> it = json.keys(); it.hasNext(); ) {
            String key = it.next();
            Long colour = Colors.parse(json.optString(key, null));
            if (colour != null) map.put(key, colour);
        }
        return map;
    }

    private static JSONObject colourJson(Map<String, Long> map) throws JSONException {
        JSONObject json = new JSONObject();
        for (Map.Entry<String, Long> entry : map.entrySet()) json.put(entry.getKey(), Colors.format(entry.getValue()));
        return json;
    }

    private static Map<Long, Long> pairMap(JSONObject json) {
        Map<Long, Long> map = new HashMap<>();
        if (json == null) return map;
        for (Iterator<String> it = json.keys(); it.hasNext(); ) {
            String from = it.next();
            Long fromColour = Colors.parse(from), toColour = Colors.parse(json.optString(from, null));
            if (fromColour != null && toColour != null) map.put(fromColour, toColour);
        }
        return map;
    }

    private static JSONObject pairJson(Map<Long, Long> map) throws JSONException {
        JSONObject json = new JSONObject();
        for (Map.Entry<Long, Long> entry : map.entrySet()) {
            json.put(Colors.format(entry.getKey()), Colors.format(entry.getValue()));
        }
        return json;
    }
}
