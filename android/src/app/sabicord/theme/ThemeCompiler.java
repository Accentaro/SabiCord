package app.sabicord.theme;

import android.graphics.Bitmap;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import app.sabicord.themes.ThemeDefinition;

/**
 * Turns a theme's token colours into stock-colour tables. For every semantic token on the active base, the token's
 * stock colour votes for the theme's colour; the most-voted target wins. The same stock colour can play several roles
 * (blurple is a fill and a text colour), so votes are also kept per role and a role row is added where its winner
 * differs. Raw colours fill in stock colours no token covered. The theme's own Phoenix rows win over everything.
 */
public final class ThemeCompiler {
    private static final Pattern BORDER = Pattern.compile("BORDER|DIVIDER|OUTLINE|STROKE");
    private static final Pattern FOREGROUND = Pattern.compile("(^|_)(TEXT|ICON|LINK|FOREGROUND|FG)(_|$)|^TEXT_|^INTERACTIVE_");
    /** The base surfaces that show the background artwork. */
    private static final String[] SURFACE_TOKENS = {"BACKGROUND_BASE_LOWEST", "BACKGROUND_BASE_LOWER", "BACKGROUND_BASE_LOW"};

    private ThemeCompiler() {}

    public static String roleOf(String token) {
        if (BORDER.matcher(token).find()) return "border";
        if (FOREGROUND.matcher(token).find()) return "fg";
        return "bg";
    }

    /** {@code art} is the decoded background, or null for none. */
    public static CompiledTheme compile(ThemeDefinition theme, String base, Bitmap art) {
        Stock stock = Stock.get();
        int baseIndex = Stock.baseIndex(base);
        Map<String, Long> themeTokens = theme.semantic.get(base);
        if (themeTokens == null) themeTokens = new HashMap<>();

        Map<Long, Map<Long, Integer>> votes = new HashMap<>();
        Map<String, Map<Long, Map<Long, Integer>>> roleVotes = new HashMap<>();
        Map<String, Long> tokens = new LinkedHashMap<>();
        for (Map.Entry<String, Stock.Ref[]> entry : stock.tokens.entrySet()) {
            String token = entry.getKey();
            Stock.Ref ref = entry.getValue()[baseIndex];
            Long from = stock.resolve(token, baseIndex);
            if (from == null) continue;
            Long to = themeTokens.get(token);
            if (to == null) {
                Long raw = theme.raw.get(ref.raw);
                if (raw != null) to = Colors.withOpacity(raw, ref.opacity, false);
            }
            if (to == null) {
                tokens.put(token, from);
                continue;
            }
            tokens.put(token, to);
            vote(votes, from, to);
            Map<Long, Map<Long, Integer>> forRole = roleVotes.get(roleOf(token));
            if (forRole == null) roleVotes.put(roleOf(token), forRole = new HashMap<>());
            vote(forRole, from, to);
        }
        // Explicit semantic colors can also be used by surface styles when Phoenix has no stock entry.
        themeTokens.forEach(tokens::putIfAbsent);

        Map<Long, Long> colours = new HashMap<>();
        for (Map.Entry<Long, Map<Long, Integer>> entry : votes.entrySet()) {
            long winner = winner(entry.getValue());
            if (winner != entry.getKey()) colours.put(entry.getKey(), winner);
        }
        Map<String, Map<Long, Long>> roles = new HashMap<>();
        for (Map.Entry<String, Map<Long, Map<Long, Integer>>> role : roleVotes.entrySet()) {
            Map<Long, Long> table = new HashMap<>();
            for (Map.Entry<Long, Map<Long, Integer>> entry : role.getValue().entrySet()) {
                long winner = winner(entry.getValue());
                Long generic = colours.get(entry.getKey());
                long genericTarget = generic == null ? entry.getKey() : generic;
                if (winner != genericTarget) table.put(entry.getKey(), winner);
            }
            if (!table.isEmpty()) roles.put(role.getKey(), table);
        }
        // Raw colours Phoenix draws directly (quote bars, thread spines) have no token to vote for them.
        for (Map.Entry<String, Long> entry : theme.raw.entrySet()) {
            Long from = stock.raw.get(entry.getKey());
            if (from != null && !colours.containsKey(from) && !from.equals(entry.getValue())) {
                colours.put(from, entry.getValue());
            }
        }
        colours.putAll(theme.phoenixColors);
        for (Map.Entry<String, Map<Long, Long>> role : theme.phoenixRoles.entrySet()) {
            Map<Long, Long> table = roles.get(role.getKey());
            if (table == null) roles.put(role.getKey(), table = new HashMap<>());
            table.putAll(role.getValue());
        }

        Set<Long> surfaces = new HashSet<>();
        Double dimming = null;
        double opacity = 1;
        if (art != null && theme.background != null) {
            dimming = theme.background.dimming;
            opacity = theme.background.opacity;
            for (String token : SURFACE_TOKENS) {
                Long stockColour = stock.resolve(token, baseIndex);
                if (stockColour == null) continue;
                surfaces.add(stockColour);
                // Surfaces inside lists keep a colour, not the artwork; it lets the artwork behind them show through.
                long themed = tokens.get(token);
                long seeThrough = dimming == null ? themed : Colors.withAlpha(themed, dimming);
                colours.put(stockColour, seeThrough);
                Map<Long, Long> fills = roles.get("bg");
                if (fills != null && fills.containsKey(stockColour)) fills.put(stockColour, seeThrough);
            }
        }
        return new CompiledTheme(colours, roles, tokens, surfaces, art, opacity, dimming,
                ThemeSurfaceRules.compile(theme.surfaceRules, tokens));
    }

    private static void vote(Map<Long, Map<Long, Integer>> votes, long from, long to) {
        Map<Long, Integer> targets = votes.get(from);
        if (targets == null) votes.put(from, targets = new LinkedHashMap<>());
        Integer count = targets.get(to);
        targets.put(to, count == null ? 1 : count + 1);
    }

    /** The most-voted target; on a tie, the first one seen (token order is stable). */
    private static long winner(Map<Long, Integer> targets) {
        long best = 0;
        int bestCount = -1;
        for (Map.Entry<Long, Integer> entry : targets.entrySet()) {
            if (entry.getValue() > bestCount) {
                best = entry.getKey();
                bestCount = entry.getValue();
            }
        }
        return best;
    }
}
