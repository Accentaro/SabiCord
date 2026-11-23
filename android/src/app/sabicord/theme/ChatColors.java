package app.sabicord.theme;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recolours the colour ints in the chat rows JSON that {@code ChatViewManager.updateRows} receives. Chat is still a
 * React Native era view manager inside Phoenix. Only integer values under keys ending in "Color" change, and the text
 * around them stays exactly as it was. Role and username colours are the user's, so they are skipped.
 */
public final class ChatColors {
    private static final Pattern COLOR = Pattern.compile("\"([A-Za-z]*Color)\"\\s*:\\s*(-?\\d+)");

    private ChatColors() {}

    public static String rewrite(String json, Recolour recolour) {
        if (json == null || json.length() < 2) return json;
        Matcher matcher = COLOR.matcher(json);
        StringBuilder out = null;
        int last = 0;
        while (matcher.find()) {
            String key = matcher.group(1);
            if (key.startsWith("role") || key.startsWith("username")) continue;
            long argb;
            try {
                argb = Long.parseLong(matcher.group(2)) & 0xffffffffL;
            } catch (NumberFormatException e) {
                continue;
            }
            Long to = recolour.mapRole(key.toLowerCase().contains("background") ? "bg" : "fg", argb);
            if (to == null) continue;
            if (out == null) out = new StringBuilder(json.length());
            out.append(json, last, matcher.start(2)).append((int) (long) to);
            last = matcher.end(2);
        }
        if (out == null) return json;
        return out.append(json, last, json.length()).toString();
    }
}
