package app.sabicord.theme;

import android.graphics.Bitmap;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * A theme ready for the op stream: Phoenix only sees resolved colours, so a theme becomes tables from Discord's stock
 * colours to the theme's, one role-less and one per role (fill, foreground, border). Immutable; swapped as a whole.
 */
public final class CompiledTheme {
    public static final CompiledTheme NONE = new CompiledTheme(Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyMap(), Collections.emptySet(), null, 1, null);

    private final Map<Long, Long> colours;
    private final Map<String, Map<Long, Long>> roles;
    /** The theme's colour for each semantic token on the active base, for our own UI. */
    private final Map<String, Long> tokens;
    /** Stock colours that mark a base surface, which gets the background artwork. */
    public final Set<Long> surfaces;
    public final Bitmap art;
    public final double artOpacity;
    /** Alpha of a surface's colour over the artwork, or null to keep the colour's own alpha. */
    public final Double dimming;

    CompiledTheme(Map<Long, Long> colours, Map<String, Map<Long, Long>> roles, Map<String, Long> tokens,
                  Set<Long> surfaces, Bitmap art, double artOpacity, Double dimming) {
        this.colours = colours;
        this.roles = roles;
        this.tokens = tokens;
        this.surfaces = surfaces;
        this.art = art;
        this.artOpacity = artOpacity;
        this.dimming = dimming;
    }

    public boolean isEmpty() { return colours.isEmpty() && roles.isEmpty(); }

    /** The theme's colour for {@code argb} under {@code role} (null for none), or null to leave it. */
    public Long map(String role, long argb) {
        Map<Long, Long> table = role == null ? null : roles.get(role);
        Long to = table == null ? null : lookup(table, argb);
        return to != null ? to : lookup(colours, argb);
    }

    /**
     * Exact matches only, for integer arrays where a value might not be a colour at all. Those arrays also hold style
     * and transition data that uses -1 (the same bits as white) and 0xff000000 as "none"; changing them breaks Back.
     */
    public Long exact(String role, long argb) {
        if ((argb >>> 24) == 0 || argb == 0xffffffffL || argb == 0xff000000L) return null;
        Map<Long, Long> table = role == null ? null : roles.get(role);
        Long to = table == null ? null : table.get(argb);
        return to != null ? to : colours.get(argb);
    }

    /** The theme's colour for a semantic token, or {@code fallback} when the token is unknown. */
    public int token(String name, int fallback) {
        Long colour = tokens.get(name);
        return colour == null ? fallback : (int) (long) colour;
    }

    /**
     * Exact match first, then the same colour at full alpha with the original alpha put back. A fully transparent
     * value is never remapped: it is as likely to be a zero (a count, padding, "none") as a colour.
     */
    private static Long lookup(Map<Long, Long> table, long argb) {
        if ((argb >>> 24) == 0) return null;
        Long to = table.get(argb);
        if (to != null) return to;
        long alpha = argb & 0xff000000L;
        if (alpha == 0xff000000L) return null;
        to = table.get(argb | 0xff000000L);
        return to == null ? null : (to & 0x00ffffffL) | alpha;
    }
}
