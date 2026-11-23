package app.sabicord.theme;

/** Colour values as 0xAARRGGBB longs, the form they take in the op stream. */
public final class Colors {
    private Colors() {}

    /**
     * Parses {@code #rgb}, {@code #rrggbb} or {@code #rrggbbaa} (the CSS order themes use). Returns null for anything
     * else, so a theme with one bad value still loads.
     */
    public static Long parse(String text) {
        if (text == null) return null;
        String hex = text.trim();
        if (hex.startsWith("#")) hex = hex.substring(1);
        try {
            if (hex.length() == 3) {
                StringBuilder full = new StringBuilder();
                for (char c : hex.toCharArray()) full.append(c).append(c);
                hex = full.toString();
            }
            if (hex.length() == 6) return 0xff000000L | Long.parseLong(hex, 16);
            if (hex.length() == 8) {
                long rgba = Long.parseLong(hex, 16);
                return ((rgba & 0xff) << 24) | (rgba >>> 8);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    /** {@code #rrggbbaa}. */
    public static String format(long argb) {
        return String.format("#%06x%02x", argb & 0xffffffL, (argb >>> 24) & 0xff);
    }

    /**
     * Applies a token's opacity the way Discord does: the opacity replaces the raw colour's alpha. Checked against all
     * 1796 token/base pairs of Discord 352.6. For a theme's own raw colour an opacity of 1 keeps the theme's alpha.
     */
    public static long withOpacity(long argb, double opacity, boolean replaceAlpha) {
        if (opacity >= 1 && !replaceAlpha) return argb;
        long alpha = Math.round(opacity * 255);
        return (alpha << 24) | (argb & 0xffffffL);
    }

    public static long withAlpha(long argb, double alpha) {
        return (Math.round(Math.max(0, Math.min(1, alpha)) * 255) << 24) | (argb & 0xffffffL);
    }
}
