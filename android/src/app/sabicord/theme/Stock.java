package app.sabicord.theme;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Discord's stock colours ({@link StockColors}): the raw palette and each semantic token's raw colour per base. */
public final class Stock {
    /** A token's colour on one base: a raw palette name and the opacity Discord applies to it. */
    public static final class Ref {
        public final String raw;
        public final double opacity;

        Ref(String raw, double opacity) {
            this.raw = raw;
            this.opacity = opacity;
        }
    }

    private static Stock instance;

    public final Map<String, Long> raw;
    /** Token name to its refs, indexed like {@link #BASES}. */
    public final Map<String, Ref[]> tokens;

    public static final String[] BASES = StockColors.BASES;

    private Stock(Map<String, Long> raw, Map<String, Ref[]> tokens) {
        this.raw = Collections.unmodifiableMap(raw);
        this.tokens = Collections.unmodifiableMap(tokens);
    }

    public static synchronized Stock get() {
        if (instance == null) instance = parse();
        return instance;
    }

    public static int baseIndex(String base) {
        for (int i = 0; i < BASES.length; i++) if (BASES[i].equals(base)) return i;
        return -1;
    }

    /** The stock colour of {@code token} on base {@code base}, or null for an unknown token. */
    public Long resolve(String token, int base) {
        Ref[] refs = tokens.get(token);
        if (refs == null) return null;
        Long colour = raw.get(refs[base].raw);
        return colour == null ? null : Colors.withOpacity(colour, refs[base].opacity, true);
    }

    private static Stock parse() {
        Map<String, Long> raw = new HashMap<>();
        for (String chunk : StockColors.RAW) {
            for (String line : chunk.split("\n")) {
                if (line.isEmpty()) continue;
                String[] fields = line.split(" ");
                raw.put(fields[0], Long.parseLong(fields[1], 16));
            }
        }
        Map<String, Ref[]> tokens = new LinkedHashMap<>();
        for (String chunk : StockColors.TOKENS) {
            for (String line : chunk.split("\n")) {
                if (line.isEmpty()) continue;
                String[] fields = line.split(" ");
                Ref[] refs = new Ref[BASES.length];
                for (int i = 0; i < BASES.length; i++) {
                    String[] ref = fields[i + 1].split(":");
                    refs[i] = new Ref(ref[0], Double.parseDouble(ref[1]));
                }
                tokens.put(fields[0], refs);
            }
        }
        return new Stock(raw, tokens);
    }
}
