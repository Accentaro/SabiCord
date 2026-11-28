package app.sabicord.theme;

import android.app.AndroidAppHelper;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.PropTable;

/**
 * Tells which Discord base (Ash, Dark, Onyx, Light) the guest is painting with. Prefer Phoenix's native host
 * background preference. When it is unavailable, the batch's opaque backgrounds vote using colours unique to each
 * base. A batch without a clear winner leaves the base as it was. Only fill tokens count: Light's surface colours
 * can appear as text on the dark bases.
 *
 * Runs as its own pass before {@link Recolour}, so a whole batch is themed for the base it was painted in.
 */
public final class BaseDetector implements OpVisitor {
    private final int backgroundProp;
    private final Map<Integer, Integer> hostBackgrounds = new HashMap<>();
    private SharedPreferences hostTheme;
    /** Opaque stock colour to the only base whose tokens use it. */
    private final Map<Long, Integer> signatures = new HashMap<>();
    private final int[] votes = new int[Stock.BASES.length];

    public BaseDetector(PropTable props) {
        backgroundProp = props.id("background");
        Stock stock = Stock.get();
        for (int base = 0; base < Stock.BASES.length; base++) {
            Long colour = stock.resolve("BACKGROUND_BASE_LOWEST", base);
            if (colour != null) hostBackgrounds.put(colour.intValue(), base);
        }
        Map<Long, Set<Integer>> owners = new HashMap<>();
        for (String token : stock.tokens.keySet()) {
            if (!"bg".equals(ThemeCompiler.roleOf(token))) continue;
            for (int base = 0; base < Stock.BASES.length; base++) {
                Long colour = stock.resolve(token, base);
                if (colour == null || (colour >>> 24) != 0xff) continue;
                Set<Integer> bases = owners.get(colour);
                if (bases == null) owners.put(colour, bases = new HashSet<>());
                bases.add(base);
            }
        }
        for (Map.Entry<Long, Set<Integer>> entry : owners.entrySet()) {
            if (entry.getValue().size() == 1) signatures.put(entry.getKey(), entry.getValue().iterator().next());
        }
    }

    /** Phoenix stores the active stock base's lowest background for its native window. */
    public int hostBase() {
        if (hostTheme == null) {
            Context context = AndroidAppHelper.currentApplication();
            if (context == null) return -1;
            hostTheme = context.getSharedPreferences("host_theme", Context.MODE_PRIVATE);
        }
        try {
            return hostBackgrounds.getOrDefault(hostTheme.getInt("background", 0), -1);
        } catch (ClassCastException ignored) {
            return -1;
        }
    }

    /** Clears the votes before a batch. */
    public void reset() { java.util.Arrays.fill(votes, 0); }

    @Override
    public void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {
        if (!topLevel || prop != backgroundProp || tag != 4) return;
        Integer base = signatures.get(OpWalker.readI64(batch.bytes(), at));
        if (base != null) votes[base]++;
    }

    /** The batch's base by vote, or -1 when no base has strictly the most votes. */
    public int winner() {
        int best = -1;
        boolean tie = false;
        for (int base = 0; base < votes.length; base++) {
            if (votes[base] == 0) continue;
            if (best == -1 || votes[base] > votes[best]) {
                best = base;
                tie = false;
            } else if (votes[base] == votes[best]) {
                tie = true;
            }
        }
        return tie ? -1 : best;
    }

    /** Votes as "dark=3 light=0 ...", for diagnostics. */
    public String describe() {
        StringBuilder out = new StringBuilder();
        for (int base = 0; base < votes.length; base++) out.append(Stock.BASES[base]).append('=').append(votes[base]).append(' ');
        return out.toString().trim();
    }

    public int signatureCount() { return signatures.size(); }
}
