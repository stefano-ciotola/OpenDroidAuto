package it.smg.hu.projection;

/**
 * Brings 16-bit PCM recorded at a multiple of Android Auto's rate (48 kHz for
 * 16 kHz) down to that rate: a low-pass FIR, then one sample in every
 * {@code factor}. The filter keeps what was cut off at the end of the last
 * piece, so pieces join without a seam.
 *
 * Why record faster at all, a test (Avanzate > Honda): if the capture's
 * minimum ALSA period is counted in frames, a higher rate makes the Honda hand
 * the microphone over more often. Its hardware stays at 16 kHz (asound.conf),
 * so the HAL's own request is no shorter; the statistics (mic-hw) tell.
 */
final class Decimator {

    /** Taps of the low-pass, odd so it has a middle. */
    static final int TAPS = 47;
    /** Kept up to this fraction of the output's half rate (Nyquist). */
    static final double PASS = 0.9;

    private final int factor_;
    private final int channels_;
    /** Q15 taps, summing to 1 (DC passes unchanged). */
    private final int[] taps_;
    /** The last TAPS - 1 input frames, per channel, then the new ones. */
    private final int[][] history_;
    /** Input frames since the last output one (0 to factor - 1). */
    private int phase_;
    /** One channel's history and new frames, reused (no garbage per piece). */
    private int[] line_ = new int[0];

    Decimator(int factor, int channels) {
        if (factor < 1 || channels < 1) {
            throw new IllegalArgumentException("factor " + factor + " channels " + channels);
        }
        factor_ = factor;
        channels_ = channels;
        taps_ = lowPass(TAPS, PASS / (2.0 * factor));
        history_ = new int[channels][TAPS - 1];
    }

    int factor() {
        return factor_;
    }

    /**
     * Windowed-sinc low-pass, cutoff as a fraction of the input rate, in Q15,
     * rounded so the taps add up to exactly 1 << 15.
     */
    static int[] lowPass(int taps, double cutoff) {
        final double[] h = new double[taps];
        final int mid = taps / 2;
        double sum = 0;
        for (int i = 0; i < taps; i++) {
            final int n = i - mid;
            final double sinc = n == 0 ? 2 * cutoff : Math.sin(2 * Math.PI * cutoff * n) / (Math.PI * n);
            final double window = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (taps - 1)); // Hamming
            h[i] = sinc * window;
            sum += h[i];
        }
        final int[] q = new int[taps];
        int total = 0;
        for (int i = 0; i < taps; i++) {
            q[i] = (int) Math.round(h[i] / sum * (1 << 15));
            total += q[i];
        }
        q[mid] += (1 << 15) - total;
        return q;
    }

    /**
     * Filters {@code length} bytes of {@code in} (interleaved 16-bit, little
     * endian) into {@code out}; returns the bytes written, about length /
     * factor rounded to whole frames.
     */
    int process(byte[] in, int length, byte[] out) {
        final int frameBytes = 2 * channels_;
        final int frames = length / frameBytes;
        final int keep = TAPS - 1;
        int written = 0;
        for (int c = 0; c < channels_; c++) {
            // This channel's history then its new frames, one array to run the filter over.
            if (line_.length < keep + frames) {
                line_ = new int[keep + frames];
            }
            final int[] line = line_;
            System.arraycopy(history_[c], 0, line, 0, keep);
            for (int f = 0; f < frames; f++) {
                final int at = f * frameBytes + 2 * c;
                line[keep + f] = (short) ((in[at] & 0xff) | (in[at + 1] << 8));
            }
            int phase = phase_;
            int outFrame = 0;
            for (int f = 0; f < frames; f++) {
                if (phase == 0) {
                    long acc = 0;
                    // line[f + keep] is the newest frame: the filter ends there.
                    for (int t = 0; t < TAPS; t++) {
                        acc += (long) taps_[t] * line[f + t];
                    }
                    int sample = (int) ((acc + (1 << 14)) >> 15);
                    if (sample > Short.MAX_VALUE) {
                        sample = Short.MAX_VALUE;
                    } else if (sample < Short.MIN_VALUE) {
                        sample = Short.MIN_VALUE;
                    }
                    final int to = outFrame * frameBytes + 2 * c;
                    out[to] = (byte) sample;
                    out[to + 1] = (byte) (sample >> 8);
                    outFrame++;
                }
                phase = phase + 1 == factor_ ? 0 : phase + 1;
            }
            System.arraycopy(line, frames, history_[c], 0, keep);
            if (c == channels_ - 1) {
                phase_ = phase;
                written = outFrame * frameBytes;
            }
        }
        return written;
    }
}
