package app.sabicord.packs;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The device's UI font files, for Valenced's {@code 'system-ui'}. Android draws it with {@code Typeface.SANS_SERIF},
 * but Phoenix also hands each font's file to its Rust text layout, so the file behind {@code sans-serif} is needed
 * too. It comes from the system font config: one file per weight and style up to Android 14, a single variable file
 * from Android 15 ({@code font_fallback.xml}).
 */
final class SystemFonts {
    private static final String[] CONFIGS = {"/system/etc/font_fallback.xml", "/system/etc/fonts.xml"};
    private static final String FONTS_DIR = "/system/fonts/";

    private static final class Entry {
        final File file;
        final int weight;
        final boolean italic;

        Entry(File file, int weight, boolean italic) {
            this.file = file;
            this.weight = weight;
            this.italic = italic;
        }
    }

    private static List<Entry> entries;

    private SystemFonts() {}

    /** The sans-serif file closest to {@code weight} and {@code italic}, or null when the config has none. */
    static synchronized File sansSerif(int weight, boolean italic) {
        if (entries == null) entries = read();
        Entry best = null;
        for (Entry entry : entries) {
            if (best == null || score(entry, weight, italic) < score(best, weight, italic)) best = entry;
        }
        return best == null ? null : best.file;
    }

    private static int score(Entry entry, int weight, boolean italic) {
        return (entry.italic == italic ? 0 : 10000) + Math.abs(entry.weight - weight);
    }

    private static List<Entry> read() {
        List<Entry> found = new ArrayList<>();
        for (String config : CONFIGS) {
            File file = new File(config);
            if (!file.isFile()) continue;
            try (InputStream in = new FileInputStream(file)) {
                XmlPullParser parser = Xml.newPullParser();
                parser.setInput(in, null);
                boolean inSans = false;
                // A <font> holds its file name as text, followed by optional <axis> tags on Android 15.
                String weight = null;
                boolean italic = false, inFont = false;
                for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
                    if (event == XmlPullParser.START_TAG && "family".equals(parser.getName())) {
                        inSans = "sans-serif".equals(parser.getAttributeValue(null, "name"));
                    } else if (event == XmlPullParser.END_TAG && "family".equals(parser.getName())) {
                        if (inSans && !found.isEmpty()) return found;
                        inSans = false;
                    } else if (inSans && event == XmlPullParser.START_TAG && "font".equals(parser.getName())) {
                        weight = parser.getAttributeValue(null, "weight");
                        italic = "italic".equals(parser.getAttributeValue(null, "style"));
                        inFont = true;
                    } else if (inFont && event == XmlPullParser.TEXT && !parser.getText().trim().isEmpty()) {
                        String name = parser.getText().trim();
                        File font = new File(name.startsWith("/") ? name : FONTS_DIR + name);
                        if (font.isFile()) found.add(new Entry(font, weight == null ? 400 : Integer.parseInt(weight), italic));
                        inFont = false;
                    } else if (event == XmlPullParser.END_TAG && "font".equals(parser.getName())) {
                        inFont = false;
                    }
                }
            } catch (Exception unreadable) {
                // Try the next config.
            }
            if (!found.isEmpty()) return found;
        }
        return found;
    }
}
