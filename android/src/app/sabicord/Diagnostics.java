package app.sabicord;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import app.sabicord.bridge.PropTable;

/**
 * {@code files/sabicord/diagnostics.txt}: unmapped colours ("prop:aarrggbb", for theme authors and the compiler),
 * parser stops ("~op..."/"~exc...") and errors. Each line is written once per launch. Nothing from a batch other than
 * colour values and prop names is ever written.
 */
public final class Diagnostics {
    public static final String TAG = "Sabicord";

    private final File file;
    private final Set<String> seen = new HashSet<>();
    private volatile PropTable props;

    public Diagnostics(File file) { this.file = file; }

    void setProps(PropTable props) { this.props = props; }

    public void unmapped(int prop, long argb) {
        PropTable table = props;
        write((table == null ? "#" + prop : table.name(prop)) + ":" + String.format("%08x", argb));
    }

    public void stopped(String reason) { write(reason); }

    public void error(String what, Throwable error) {
        Log.e(TAG, what, error);
        write("!" + what + ": " + error);
    }

    public void info(String line) { Log.i(TAG, line); }

    private void write(String line) {
        synchronized (seen) {
            if (!seen.add(line)) return;
        }
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "diagnostics not writable", e);
        }
    }
}
