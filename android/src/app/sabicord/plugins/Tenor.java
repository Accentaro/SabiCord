package app.sabicord.plugins;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;

/** Adapts the same Tenor endpoints used by the Valenced provider. */
final class Tenor {
    private Tenor() {}

    static JSONArray gifs(String key, String rendition, String query, String language, int limit) throws Exception {
        String format;
        switch (rendition) {
            case "original": format = "gif"; break;
            case "fixed_height_small": format = "nanogif"; break;
            default: format = "tinygif";
        }
        Uri.Builder url = endpoint(key, query.isEmpty() ? "trending" : "search", language)
                .appendQueryParameter("limit", Integer.toString(Math.min(50, limit)))
                .appendQueryParameter("contentfilter", "medium");
        if (!query.isEmpty()) url.appendQueryParameter("q", query);
        JSONArray data = Giphy.fetch(url).getJSONArray("results");
        JSONArray result = new JSONArray();
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            JSONArray mediaList = item.optJSONArray("media");
            JSONObject media = mediaList == null ? null : mediaList.optJSONObject(0);
            if (media == null) continue;
            JSONObject original = media.optJSONObject("gif");
            JSONObject preview = media.optJSONObject(format);
            if (preview == null) preview = original;
            if (original == null || preview == null) continue;
            String id = item.optString("id"), small = preview.optString("url"), full = original.optString("url");
            JSONArray dims = preview.optJSONArray("dims");
            String share = item.optString("itemurl");
            if (dims == null || dims.optInt(0) <= 0 || dims.optInt(1) <= 0 || id.isEmpty() ||
                    !media(small) || !media(full) || !share.startsWith("https://tenor.com/")) continue;
            result.put(new JSONObject().put("id", "tenor:" + id).put("title", item.optString("title"))
                    .put("url", share).put("src", small).put("preview", small).put("gif_src", full)
                    .put("width", dims.getInt(0)).put("height", dims.getInt(1)));
        }
        return result;
    }

    static JSONArray categories(String key, String language) throws Exception {
        JSONArray data = Giphy.fetch(endpoint(key, "categories", language).appendQueryParameter("type", "featured"))
                .getJSONArray("tags");
        JSONArray result = new JSONArray();
        for (int i = 0; i < data.length() && result.length() < 32; i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("searchterm"), src = item.optString("image");
            if (!name.isEmpty() && media(src)) result.put(new JSONObject().put("name", name).put("src", src));
        }
        return result;
    }

    static JSONArray suggestions(String key, String query, String language) throws Exception {
        return Giphy.fetch(endpoint(key, "search_suggestions", language)
                .appendQueryParameter("q", query).appendQueryParameter("limit", "5")).getJSONArray("results");
    }

    private static Uri.Builder endpoint(String key, String path, String language) {
        return Uri.parse("https://api.tenor.com/v1/" + path).buildUpon()
                .appendQueryParameter("key", key).appendQueryParameter("locale", language.replace('-', '_'));
    }

    private static boolean media(String url) {
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        return "https".equals(uri.getScheme()) && host != null && host.matches("(c|media[0-9]*)\\.tenor\\.com");
    }
}
