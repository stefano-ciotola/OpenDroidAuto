package it.smg.hu.projection;

/**
 * A plain gain on the microphone, for a head unit whose capture comes in
 * low: 16-bit samples multiplied and kept within range. Off (0 dB) unless
 * chosen (Impostazioni > Prove): it raises the noise with the voice, so it
 * is a remedy for a level that is too low, not an improvement.
 */
public final class MicGain {

    /**
     * The gains offered, dB. Up to 24: the Honda's microphone has been seen
     * to peak between -34 and -46 dB with a voice in it (statistics of 6 and
     * 17 December 2026), where a voice is expected around -12.
     */
    private static final int[] STEPS = {0, 6, 12, 18, 24};
    /** Fixed point: 12 bits after the point. */
    private static final int ONE = 1 << 12;
    /** Where a voice's loudest moments should be, dB below full scale. */
    public static final int TARGET_PEAK_DB = -12;

    private MicGain() {
    }

    /** The nearest gain offered: anything else that was saved is brought to it. */
    public static int valid(int db) {
        int best = STEPS[0];
        for (int step : STEPS) {
            if (Math.abs(step - db) < Math.abs(best - db)) {
                best = step;
            }
        }
        return best;
    }

    /** The gain after this one, round and round. */
    public static int next(int db) {
        final int now = valid(db);
        for (int i = 0; i < STEPS.length; i++) {
            if (STEPS[i] == now) {
                return STEPS[(i + 1) % STEPS.length];
            }
        }
        return STEPS[0];
    }

    /** The largest gain offered. */
    public static int max() {
        return STEPS[STEPS.length - 1];
    }

    /**
     * The gain to choose after a voice peaked at peakDb with gainDb on: the
     * largest one offered that keeps the peak at TARGET_PEAK_DB or under,
     * rather a little quiet than clipped. A peak at full scale may have
     * been clipped by any amount: it only tells to come down.
     */
    public static int suggest(int peakDb, int gainDb) {
        final int want = valid(gainDb) + (TARGET_PEAK_DB - peakDb);
        int best = STEPS[0];
        for (int step : STEPS) {
            if (step <= want) {
                best = step;
            }
        }
        return best;
    }

    /** The multiplier for db, in 1/4096. */
    static int factor(int db) {
        return (int) Math.round(Math.pow(10.0, valid(db) / 20.0) * ONE);
    }

    /**
     * Raises the little-endian 16-bit samples in pcm[0..length) by db, in
     * place; a sample that would overflow stays at the limit.
     */
    public static void apply(byte[] pcm, int length, int db) {
        final int factor = factor(db);
        if (factor == ONE || pcm == null) {
            return;
        }
        final int end = Math.min(length, pcm.length) & ~1;
        for (int i = 0; i < end; i += 2) {
            final int sample = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            // In 64 bits: the largest sample times the largest factor is at the edge of 32.
            long raised = ((long) sample * factor) >> 12;
            if (raised > Short.MAX_VALUE) {
                raised = Short.MAX_VALUE;
            } else if (raised < Short.MIN_VALUE) {
                raised = Short.MIN_VALUE;
            }
            pcm[i] = (byte) raised;
            pcm[i + 1] = (byte) (raised >> 8);
        }
    }
}
