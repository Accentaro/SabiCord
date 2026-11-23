package app.sabicord.themes;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import app.sabicord.theme.Colors;
import app.sabicord.theme.Stock;

/**
 * Reads the single-file theme formats people already have:
 * <ul>
 *   <li>Sabicord: {@code colors: {semantic: {<base>: {...}}, raw: {...}}} (Valenced's {@code ThemeColors}).</li>
 *   <li>Vendetta (spec 2): {@code semanticColors: {TOKEN: [dark, light]}, rawColors, background {url, alpha}}.</li>
 *   <li>Bunny (spec 3): {@code main: {type, semantic: {TOKEN: "#hex" | {type, value, opacity}}, raw, background}}.</li>
 * </ul>
 */
public final class ThemeFormats {
    private static final String[] DARK_BASES = {"dark", "darker", "midnight"};

    private ThemeFormats() {}

    public static ThemeDefinition parse(JSONObject json) throws JSONException {
        if (json.has("colors")) return ThemeDefinition.fromJson(json);
        if (json.has("main") && json.optInt("spec", 0) == 3) return bunny(json);
        if (json.has("semanticColors") || json.has("rawColors")) return vendetta(json);
        throw new JSONException("not a theme: expected \"colors\", \"semanticColors\" or a spec 3 \"main\"");
    }

    private static ThemeDefinition vendetta(JSONObject json) {
        Map<String, Map<String, Long>> semantic = new LinkedHashMap<>();
        JSONObject colours = json.optJSONObject("semanticColors");
        if (colours != null) {
            for (Iterator<String> it = colours.keys(); it.hasNext(); ) {
                String token = it.next();
                JSONArray pair = colours.optJSONArray(token);
                if (pair == null) continue;
                // Index 0 is dark, 1 is light; false or a missing entry keeps Discord's colour.
                Long dark = Colors.parse(pair.optString(0, null));
                Long light = pair.length() > 1 ? Colors.parse(pair.optString(1, null)) : null;
                if (dark != null) for (String base : DARK_BASES) put(semantic, base, token, dark);
                if (light != null) put(semantic, "light", token, light);
            }
        }
        Map<String, Long> raw = ThemeDefinition.colourMap(json.optJSONObject("rawColors"));
        // Vendetta themes make surfaces see-through with their own colours, so surfaces keep their own alpha.
        return new ThemeDefinition(json.optString("name", "Untitled theme"), json.optString("description", ""),
                ThemeDefinition.authors(json.opt("authors")), semantic, raw,
                ThemeDefinition.background(json.optJSONObject("background"), null), new HashMap<>(), new HashMap<>());
    }

    private static ThemeDefinition bunny(JSONObject json) {
        JSONObject main = json.optJSONObject("main");
        Map<String, Long> raw = ThemeDefinition.colourMap(main.optJSONObject("raw"));
        boolean light = "light".equals(main.optString("type"));
        Map<String, Map<String, Long>> semantic = new LinkedHashMap<>();
        JSONObject colours = main.optJSONObject("semantic");
        if (colours != null) {
            for (Iterator<String> it = colours.keys(); it.hasNext(); ) {
                String token = it.next();
                Long colour = bunnyColour(colours.opt(token), raw);
                if (colour == null) continue;
                if (light) put(semantic, "light", token, colour);
                else for (String base : DARK_BASES) put(semantic, base, token, colour);
            }
        }
        JSONObject meta = json.optJSONObject("display");
        String name = meta != null ? meta.optString("name", json.optString("name", "Untitled theme")) : json.optString("name", "Untitled theme");
        String description = meta != null ? meta.optString("description", "") : json.optString("description", "");
        Object authors = meta != null && meta.has("authors") ? meta.opt("authors") : json.opt("authors");
        return new ThemeDefinition(name, description, ThemeDefinition.authors(authors), semantic, raw,
                ThemeDefinition.background(main.optJSONObject("background"), null), new HashMap<>(), new HashMap<>());
    }

    /** A spec 3 semantic value: a hex string, or {type: "color" | "raw", value, opacity}. */
    private static Long bunnyColour(Object value, Map<String, Long> themeRaw) {
        if (value instanceof String) return Colors.parse((String) value);
        if (!(value instanceof JSONObject)) return null;
        JSONObject reference = (JSONObject) value;
        String target = reference.optString("value", null);
        Long colour;
        if ("raw".equals(reference.optString("type"))) {
            colour = themeRaw.get(target);
            if (colour == null) colour = Stock.get().raw.get(target);
        } else {
            colour = Colors.parse(target);
        }
        if (colour == null) return null;
        return reference.has("opacity") ? Colors.withAlpha(colour, reference.optDouble("opacity", 1)) : colour;
    }

    private static void put(Map<String, Map<String, Long>> semantic, String base, String token, long colour) {
        Map<String, Long> tokens = semantic.get(base);
        if (tokens == null) semantic.put(base, tokens = new LinkedHashMap<>());
        tokens.put(token, colour);
    }
}
