package app.sabicord.plugins;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Adapts Giphy responses to the result objects consumed by Phoenix's GIF picker. */
final class Giphy {
    private Giphy() {}

    static JSONArray gifs(String key, String rendition, String query, String language, int limit) throws Exception {
        boolean trending = query.isEmpty();
        Uri.Builder url = endpoint(key, trending ? "gifs/trending" : "gifs/search")
                .appendQueryParameter("limit", Integer.toString(Math.min(50, limit)))
                .appendQueryParameter("rating", "pg-13");
        if (!trending) url.appendQueryParameter("q", query).appendQueryParameter("lang", language);
        JSONArray data = get(url);
        JSONArray result = new JSONArray();
        for (int i = 0; i < data.length(); i++) {
            JSONObject gif = normalize(data.optJSONObject(i), rendition);
            if (gif != null) result.put(gif);
        }
        return result;
    }

    static JSONArray categories(String key, String rendition) throws Exception {
        JSONArray data = get(endpoint(key, "gifs/categories"));
        JSONArray result = new JSONArray();
        for (int i = 0; i < data.length() && result.length() < 32; i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name");
            JSONObject gif = normalize(item.optJSONObject("gif"), rendition);
            if (!name.isEmpty() && gif != null)
                result.put(new JSONObject().put("name", name).put("src", gif.getString("src")));
        }
        return result;
    }

    static JSONArray suggestions(String key, String query) throws Exception {
        JSONArray data = get(endpoint(key, "gifs/search/tags")
                .appendQueryParameter("q", query).appendQueryParameter("limit", "5"));
        JSONArray result = new JSONArray();
        for (int i = 0; i < data.length() && result.length() < 5; i++) {
            JSONObject item = data.optJSONObject(i);
            String name = item == null ? "" : item.optString("name");
            if (!name.isEmpty()) result.put(name);
        }
        return result;
    }

    private static Uri.Builder endpoint(String key, String path) {
        return Uri.parse("https://api.giphy.com/v1/" + path).buildUpon().appendQueryParameter("api_key", key);
    }

    private static JSONArray get(Uri.Builder url) throws Exception {
        return fetch(url).getJSONArray("data");
    }

    static JSONObject fetch(Uri.Builder url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url.build().toString()).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(1800);
        connection.setReadTimeout(1800);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Giphy request failed");
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int read; (read = input.read(buffer)) != -1; ) {
                    if (output.size() + read > 2_000_000) throw new IOException("Giphy response is too large");
                    output.write(buffer, 0, read);
                }
                return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject normalize(JSONObject item, String rendition) throws Exception {
        if (item == null) return null;
        JSONObject images = item.optJSONObject("images");
        if (images == null) return null;
        JSONObject original = images.optJSONObject("original");
        if (original == null) return null;
        String id = item.optString("id"), full = original.optString("url");
        if (!id.matches("[A-Za-z0-9]{1,80}") || !media(full)) return null;
        JSONObject preview = images.optJSONObject(rendition);
        if (!usablePreview(preview)) {
            if (!usablePreview(original)) return null;
            preview = original;
        }
        String small = preview.getString("url");
        int width = preview.getInt("width"), height = preview.getInt("height");
        return new JSONObject().put("id", "giphy:" + id).put("title", item.optString("title"))
                .put("url", "https://giphy.com/gifs/" + id).put("src", small).put("preview", small)
                .put("gif_src", full).put("width", width).put("height", height);
    }

    private static boolean usablePreview(JSONObject image) {
        return image != null && media(image.optString("url")) && image.optInt("width") > 0 && image.optInt("height") > 0;
    }

    private static boolean media(String url) {
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        return "https".equals(uri.getScheme()) && host != null && host.matches("media[0-9]*\\.giphy\\.com");
    }
}
