package app.sabicord.plugins;

import android.icu.text.BreakIterator;
import android.icu.text.UnicodeSet;

import java.util.Locale;

/** Removes complete graphemes from a display string while preserving its surrounding label. */
final class DisplayText {
    private final UnicodeSet leading, containing, edges;
    private final BreakIterator clusters = BreakIterator.getCharacterInstance(Locale.ROOT);

    DisplayText(String leading, String containing, String edges) {
        this.leading = new UnicodeSet(leading).freeze();
        this.containing = new UnicodeSet(containing).freeze();
        this.edges = new UnicodeSet(edges).freeze();
    }

    String remove(String text) {
        if (!leading.containsSome(text) && !containing.containsSome(text)) return text;
        StringBuilder result = new StringBuilder(text.length());
        int copied = 0;
        clusters.setText(text);
        try {
            for (int from = clusters.first(), end; (end = clusters.next()) != BreakIterator.DONE; from = end) {
                if (leading.contains(text.codePointAt(from)) || containing.containsSome(text.substring(from, end))) {
                    result.append(text, copied, from);
                    copied = end;
                }
            }
        } finally {
            clusters.setText("");
        }
        if (copied == 0) return text;
        result.append(text, copied, text.length());
        int start = 0, end = result.length();
        while (start < end && edges.contains(result.codePointAt(start))) start += Character.charCount(result.codePointAt(start));
        while (end > start && edges.contains(result.codePointBefore(end))) end -= Character.charCount(result.codePointBefore(end));
        return start == end ? text : result.substring(start, end);
    }
}
