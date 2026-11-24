package app.sabicord;

/**
 * Switches for measuring startup, read once from system properties so they work on a phone that is not rooted:
 * {@code adb shell setprop debug.sabicord.skip icons,fonts} leaves those features off, {@code debug.sabicord.off 1} turns
 * Sabicord off, {@code debug.sabicord.perf 1} logs how long each startup stage and each slow op batch took (tag
 * Sabicord, lines starting with "perf"). With none set it costs three property reads.
 */
public final class Perf {
    private static final boolean OFF = "1".equals(property("debug.sabicord.off"));
    private static final boolean LOG = "1".equals(property("debug.sabicord.perf"));
    private static final String SKIPPED = "," + property("debug.sabicord.skip") + ",";
    /** Batches slower than this are logged, in nanoseconds. */
    private static final long SLOW_BATCH = 4_000_000;

    private static long clock = System.nanoTime();

    private Perf() {}

    /** True when Sabicord should not run at all. */
    public static boolean off() { return OFF; }

    /** True when {@code feature} (plugins, theme, icons, fonts, emoji, staff, ops, chat) should be left off. */
    public static boolean skip(String feature) { return SKIPPED.contains("," + feature + ","); }

    public static boolean enabled() { return LOG; }

    /** Logs the time since the last lap, or since startup began. */
    public static void lap(Diagnostics diagnostics, String stage) {
        if (!LOG) return;
        long now = System.nanoTime();
        diagnostics.info("perf " + stage + " +" + (now - clock) / 1_000_000 + " ms");
        clock = now;
    }

    /** Logs one op batch's processing time when it was slow. */
    public static void batch(Diagnostics diagnostics, long began, int bytes) {
        long took = System.nanoTime() - began;
        if (took > SLOW_BATCH) diagnostics.info("perf slow batch " + took / 1_000_000 + " ms, " + bytes + " bytes");
    }

    private static String property(String name) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class).invoke(null, name, "");
        } catch (ReflectiveOperationException unavailable) {
            return "";
        }
    }
}
