package it.smg.hu.projection;

/** One instance per AudioTrack. Keep the accepted prefix even on a later error. */
abstract class PcmWriter {
    private static final int ZERO_RETRIES = 3;
    int accepted;

    abstract boolean active();
    abstract int write(byte[] data, int offset, int length);

    // Returns a positive count on completion, zero on stop/stall or the track error.
    final int writeFully(byte[] data) {
        accepted = 0;
        int zeros = 0;
        while (accepted < data.length && active()) {
            int remaining = data.length - accepted;
            int n = write(data, accepted, remaining);
            if (n < 0) return n;
            if (n > remaining) throw new IllegalStateException("Invalid AudioTrack byte count");
            if (n == 0) {
                if (++zeros > ZERO_RETRIES) return 0;
                try {
                    Thread.sleep(2);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            } else {
                accepted += n;
                zeros = 0;
            }
        }
        return accepted == data.length ? accepted : 0;
    }
}
