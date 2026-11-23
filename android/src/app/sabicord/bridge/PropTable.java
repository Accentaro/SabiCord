package app.sabicord.bridge;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The host's prop name table ("PhxUI.PROPS"): op prop keys and event keys are indexes into it. The class holding it is
 * obfuscated, so it is found by shape and content: a class whose only fields are a static {@code String[]} and a static
 * {@code HashMap}, and whose array holds the names we rely on. The dex scan runs once per app build; the class name it
 * finds is remembered next to the build's version and checked by content on every launch.
 */
public final class PropTable {
    private static final String[] REQUIRED = {"accessibilityId", "background", "color", "on", "press", "text", "uri"};

    private final String[] names;
    private final Map<String, Integer> ids = new HashMap<>();

    private PropTable(String[] names) {
        this.names = names;
        for (int i = 0; i < names.length; i++) ids.put(names[i], i);
    }

    /** The prop id for {@code name}, or -1 when this build has no such prop. */
    public int id(String name) {
        Integer id = ids.get(name);
        return id == null ? -1 : id;
    }

    public String name(int id) { return id >= 0 && id < names.length ? names[id] : "#" + id; }

    public int size() { return names.length; }

    /**
     * Finds the table in the app's own classes. {@code cache} holds "buildKey className" from an earlier launch.
     * Returns null when no class matches; theming and injection then stay off.
     */
    public static PropTable find(String apkPath, String buildKey, File cache, ClassLoader loader) throws Exception {
        String remembered = readCache(cache, buildKey);
        if (remembered != null) {
            String[] table = tableOf(remembered, loader);
            if (table != null) return new PropTable(table);
        }
        for (String candidate : candidates(apkPath)) {
            String[] table = tableOf(candidate, loader);
            if (table == null) continue;
            try (FileOutputStream out = new FileOutputStream(cache)) {
                out.write((buildKey + " " + candidate + "\n").getBytes(StandardCharsets.UTF_8));
            }
            return new PropTable(table);
        }
        return null;
    }

    private static String readCache(File cache, String buildKey) {
        if (!cache.isFile()) return null;
        try (FileInputStream in = new FileInputStream(cache)) {
            String[] fields = new String(readAll(in), StandardCharsets.UTF_8).trim().split(" ");
            return fields.length == 2 && fields[0].equals(buildKey) ? fields[1] : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** The static String[] of {@code className} when it looks like the prop table, else null. */
    private static String[] tableOf(String className, ClassLoader loader) {
        try {
            Class<?> type = Class.forName(className, true, loader);
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || field.getType() != String[].class) continue;
                field.setAccessible(true);
                String[] table = (String[]) field.get(null);
                if (table == null || table.length < 500) continue;
                if (Arrays.asList(table).containsAll(Arrays.asList(REQUIRED))) return table;
            }
        } catch (Throwable ignored) {
            // Not the class we want.
        }
        return null;
    }

    // ---- dex scan -------------------------------------------------------------------------------------------------

    /** Classes in the APK whose fields are exactly a static String[] and a static HashMap. */
    private static List<String> candidates(String apkPath) throws Exception {
        List<String> found = new ArrayList<>();
        try (ZipFile apk = new ZipFile(apkPath)) {
            Enumeration<? extends ZipEntry> entries = apk.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.startsWith("classes") || !name.endsWith(".dex") || name.contains("/")) continue;
                try (InputStream in = apk.getInputStream(entry)) {
                    new Dex(readAll(in)).collect(found);
                }
            }
        }
        return found;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1 << 16];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** Just enough of the dex format to read class field lists. */
    private static final class Dex {
        private final byte[] data;
        private int position;

        Dex(byte[] data) { this.data = data; }

        void collect(List<String> found) {
            int stringIds = u32(60), typeIds = u32(68), fieldIds = u32(84);
            int classCount = u32(96), classDefs = u32(100);
            for (int i = 0; i < classCount; i++) {
                int def = classDefs + i * 32;
                int classData = u32(def + 24);
                if (classData == 0) continue;
                position = classData;
                int staticCount = uleb(), instanceCount = uleb();
                uleb();
                uleb();
                if (staticCount != 2 || instanceCount != 0) continue;
                // Field indexes are delta-encoded, each followed by its access flags.
                int firstIndex = uleb();
                uleb();
                int secondIndex = firstIndex + uleb();
                String first = fieldType(stringIds, typeIds, fieldIds, firstIndex);
                String second = fieldType(stringIds, typeIds, fieldIds, secondIndex);
                boolean match = ("[Ljava/lang/String;".equals(first) && "Ljava/util/HashMap;".equals(second))
                        || ("Ljava/util/HashMap;".equals(first) && "[Ljava/lang/String;".equals(second));
                if (!match) continue;
                String descriptor = typeName(stringIds, typeIds, u32(def));
                found.add(descriptor.substring(1, descriptor.length() - 1).replace('/', '.'));
            }
        }

        private String fieldType(int stringIds, int typeIds, int fieldIds, int field) {
            int typeIndex = u16(fieldIds + field * 8 + 2);
            return typeName(stringIds, typeIds, typeIndex);
        }

        private String typeName(int stringIds, int typeIds, int type) {
            int stringIndex = u32(typeIds + type * 4);
            int at = u32(stringIds + stringIndex * 4);
            int saved = position;
            position = at;
            int length = uleb();
            int start = position;
            position = saved;
            // Type descriptors are ASCII, so MUTF-8 decodes as UTF-8 here.
            return new String(data, start, length, StandardCharsets.UTF_8);
        }

        private int u16(int at) { return (data[at] & 0xff) | (data[at + 1] & 0xff) << 8; }

        private int u32(int at) {
            return (data[at] & 0xff) | (data[at + 1] & 0xff) << 8 | (data[at + 2] & 0xff) << 16 | (data[at + 3] & 0xff) << 24;
        }

        private int uleb() {
            int result = 0, shift = 0, b;
            do {
                b = data[position++] & 0xff;
                result |= (b & 0x7f) << shift;
                shift += 7;
            } while ((b & 0x80) != 0 && shift < 35);
            return result;
        }
    }
}
