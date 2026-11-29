package app.sabicord.motion;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;

/** Tunes verified Phoenix 357200 programs without taking ownership of their pan inputs or lifecycles. */
public final class PhoenixMotion implements OpVisitor {
    private static final int REGISTER = 22;
    private static final int NAVIGATOR = 0x94982300;
    private static final int PROFILE = 0x7607ea98;
    private static final int[] NAVIGATOR_TIMINGS = {39, 53, 66, 84, 97};
    private static final int[] PROFILE_TIMINGS = {24};

    @Override public void motion(Batch batch, int start, int end) {
        byte[] words = batch.bytes();
        for (int at = start; at <= end - 16; at += 4) {
            if (OpWalker.readI32(words, at) != REGISTER) continue;
            int key = OpWalker.readI32(words, at + 8), count = OpWalker.readI32(words, at + 12);
            if (count > (end - at - 16) / 4) continue;
            int[] timings;
            if (key == NAVIGATOR && count == 288) timings = NAVIGATOR_TIMINGS;
            else if (key == PROFILE && count == 39) timings = PROFILE_TIMINGS;
            else continue;
            // The picker uses a different navigator record. Its mounted view already has a shared axis.
            if (!Motion.enabled()) continue;
            int body = at + 16;
            for (int offset : timings) tuneTiming(batch, words, body + offset * 4);
            at = body + count * 4 - 4;
        }
    }

    private static void tuneTiming(Batch batch, byte[] words, int offset) {
        if (OpWalker.readI32(words, offset) != 2
                || scalar(words, offset + 20) != .01f || scalar(words, offset + 24) != 2f) return;
        float duration = scalar(words, offset + 28);
        if (duration != 200f && duration != 250f && duration != 300f) return;
        batch.put32(offset + 28, Float.floatToIntBits(duration == 200f ? 225f : 285f));
        batch.put32(offset + 32, 5); // Cubic Bézier.
        Motion.writeCurve(batch, offset + 36);
    }

    private static float scalar(byte[] words, int offset) {
        return Float.intBitsToFloat(OpWalker.readI32(words, offset));
    }
}
