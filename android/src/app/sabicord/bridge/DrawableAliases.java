package app.sabicord.bridge;

import android.content.res.AssetManager;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Phoenix's mapping from drawable aliases to Android resource names. */
public final class DrawableAliases {
    private static final Map<AssetManager, Map<String, String>> TABLES = new WeakHashMap<>();

    private DrawableAliases() {}

    public static synchronized Map<String, String> read(AssetManager assets) throws IOException {
        Map<String, String> table = TABLES.get(assets);
        if (table != null) return table;
        Map<String, String> aliases = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                assets.open("phoenix_fat_client_aliases.txt"), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                String[] fields = line.trim().split(" ");
                if (fields.length == 3 && fields[0].equals("drawable")) aliases.put(fields[1], fields[2]);
            }
        }
        table = Collections.unmodifiableMap(aliases);
        TABLES.put(assets, table);
        return table;
    }
}
