package it.smg.hu.projection;

import it.smg.libs.common.Log;
import it.smg.libs.common.SpeexEcho;

/**
 * The echo canceller for calls (enabled by default on Honda): whoever is
 * on the line hears their own voice back, because JazzPlay plays it through
 * the car's speakers and the car's microphone picks it up. The Honda's own
 * canceller only works for its Bluetooth calls, and the phone's cannot cope
 * with the delay of this chain. JazzPlay has both signals, what it plays and
 * what the microphone hears, so it takes the one out of the other.
 *
 * Two sides share a timeline of 16 kHz samples, counted from the moment the
 * microphone opens:
 *
 * - every AudioCodec has a {@link Tap}: what it writes to its AudioTrack is
 *   brought to 16 kHz mono and added to the timeline where it starts playing
 *   (when written, for a track that had run empty; right after the sound
 *   before it otherwise);
 * - the microphone's thread has a {@link Session}: for each piece it reads,
 *   it takes the same stretch of the timeline and hands both to the
 *   {@link Engine} (speexdsp behind JNI, common/src/main/cpp/aec), which
 *   finds how late the echo is and takes it out, in place.
 *
 * Nothing here may break a call: a format it does not handle, a library that
 * does not load, an exception or a processor that cannot keep up all end with
 * the microphone passing through as it is, and the statistics saying why.
 */
public final class EchoCanceller {

    private static final String TAG = "EchoCanceller";

    /** The signal processing: speexdsp in the app, a stand-in in the tests. */
    public interface Engine {
        /** A canceller, or 0. */
        long create(int noiseSuppressDb);

        void destroy(long handle);

        /** The delay the last call ended with, to start from. */
        void hint(long handle, int delayMs);

        /**
         * {@code samples} (whole frames) of the microphone, 16-bit little
         * endian, changed in place; false if it did nothing.
         */
        boolean process(long handle, byte[] mic, short[] ref, int samples);

        /** Fills {@link SpeexEcho#STATS} values (SpeexEcho.STAT_*). */
        void stats(long handle, int[] out);
    }

    /** Where the delay found in a call is kept for the next one (Settings.Audio). */
    public interface DelayStore {
        /** -1 for none. */
        int delayMs();

        void delayMs(int delayMs);
    }

    interface Clock {
        long nanos();
    }

    static final int RATE = 16000;
    /** The engine's frame, 10 ms. */
    static final int FRAME = 160;
    /** The timeline kept: two seconds, a power of two. */
    static final int RING = 1 << 15;
    private static final int MASK = RING - 1;
    /**
     * The microphone reads the timeline this far behind its own time (30 ms):
     * a playback thread that writes a moment late still gets its sound in. It
     * only makes the echo look that much earlier, and it is never that early.
     */
    static final int LAG = RATE * 30 / 1000;
    /** A tap this far behind the clock (100 ms) with a track said to be playing has lost its place. */
    static final int STRAY = RATE * 100 / 1000;
    /** The load and the statistics are worked out every this many pieces (a second). */
    static final int WINDOW = 50;
    /**
     * The microphone's place on the timeline. A piece is taken to end when it
     * is read; but the Honda hands the microphone over in blocks, so most
     * pieces are read some time after they ended, and only the freshest one
     * of a stretch tells where the microphone really is. The first
     * FIRST_ALIGN pieces settle it (the very first may be a whole block
     * old); after that it is checked every WINDOW pieces and moved only if
     * even the freshest was off by more than RESYNC (60 ms): samples were
     * lost on the way.
     */
    static final int FIRST_ALIGN = 10;
    static final int RESYNC = RATE * 60 / 1000;
    /** Three windows in a row above this share of real time: the processor cannot keep up. */
    static final int MAX_LOAD = 60;
    static final int SLOW_WINDOWS = 3;
    /** Refused pieces before giving up. */
    static final int MAX_REFUSALS = 10;
    /** How far the steady noise is pushed down, dB: little, the phone does its own. */
    static final int NOISE_SUPPRESS_DB = 6;

    private static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public long nanos() {
            return System.nanoTime();
        }
    };

    private static final EchoCanceller APP = new EchoCanceller(SYSTEM_CLOCK);

    private static final Engine SPEEX = new Engine() {
        @Override
        public long create(int noiseSuppressDb) {
            return SpeexEcho.nativeCreate(noiseSuppressDb);
        }

        @Override
        public void destroy(long handle) {
            SpeexEcho.nativeDestroy(handle);
        }

        @Override
        public void hint(long handle, int delayMs) {
            SpeexEcho.nativeHint(handle, delayMs);
        }

        @Override
        public boolean process(long handle, byte[] mic, short[] ref, int samples) {
            return SpeexEcho.nativeProcess(handle, mic, ref, samples) == samples;
        }

        @Override
        public void stats(long handle, int[] out) {
            SpeexEcho.nativeStats(handle, out);
        }
    };

    private final Clock clock_;
    private final Object lock_ = new Object();
    /** What was played, summed, at each place of the timeline from readPos_ on. */
    private final int[] ring_ = new int[RING];
    /** The next place of the timeline the microphone takes; everything before it is gone. */
    private long readPos_;
    private long epochNanos_;
    /** Changes at each opening: a tap finds its place again. */
    private int sessionId_;
    private volatile boolean listening_;
    private Session session_;
    /** Samples that came after the microphone had passed their place, or too far ahead. */
    private long late_;
    private long over_;
    private int strays_;
    private int brokenTaps_;
    private String refusal_ = "";

    EchoCanceller(Clock clock) {
        clock_ = clock;
    }

    static EchoCanceller app() {
        return APP;
    }

    /** speexdsp behind JNI; null if its library did not load on this head unit. */
    static Engine speex() {
        return SpeexEcho.load() ? SPEEX : null;
    }

    /** Says what went wrong; never the reason for more to go wrong (no logger in the tests). */
    private static void log(String message, Throwable e) {
        try {
            Log.e(TAG, message, e);
        } catch (Throwable ignored) {
            // Nothing to say it with.
        }
    }

    private long position(long nanos) {
        return (nanos - epochNanos_) * RATE / 1000000000L;
    }

    /** Why the last {@link #open} gave no session. */
    String refusal() {
        synchronized (lock_) {
            return refusal_;
        }
    }

    /**
     * The tap of an AudioCodec playing this format; null for one that cannot
     * be brought to the timeline (only 16-bit at 16 or 48 kHz, mono or stereo:
     * all that Android Auto plays).
     */
    Tap tap(int sampleRate, int channels, int sampleBits) {
        if (sampleBits != 16 || (channels != 1 && channels != 2) || (sampleRate != RATE && sampleRate != 3 * RATE)) {
            return null;
        }
        return new Tap(sampleRate / RATE, channels);
    }

    /**
     * The microphone opens. A session if it records what the engine takes
     * (16 kHz mono 16-bit) and the engine is there; null otherwise, with
     * {@link #refusal()} saying why.
     */
    synchronized Session open(Engine engine, DelayStore store, int sampleRate, int channels, int sampleBits) {
        final Session previous;
        synchronized (lock_) {
            previous = session_;
        }
        if (previous != null) {
            previous.close();
        }
        if (sampleRate != RATE || channels != 1 || sampleBits != 16) {
            return refuse(sampleRate + " Hz " + channels + " ch " + sampleBits + " bit");
        }
        if (engine == null) {
            return refuse("no library " + SpeexEcho.loadError());
        }
        long handle = 0;
        int hint = -1;
        try {
            handle = engine.create(NOISE_SUPPRESS_DB);
            if (handle != 0 && store != null) {
                hint = store.delayMs();
                if (hint >= 0) {
                    engine.hint(handle, hint);
                }
            }
        } catch (Throwable e) {
            if (handle != 0) {
                try {
                    engine.destroy(handle);
                } catch (Throwable ignored) {
                }
            }
            log("the echo canceller did not start", e);
            return refuse("start " + e.getClass().getSimpleName());
        }
        if (handle == 0) {
            return refuse("no memory");
        }
        final Session session = new Session(engine, handle, store, hint);
        synchronized (lock_) {
            java.util.Arrays.fill(ring_, 0);
            epochNanos_ = clock_.nanos();
            readPos_ = -LAG;
            sessionId_++;
            late_ = 0;
            over_ = 0;
            strays_ = 0;
            brokenTaps_ = 0;
            refusal_ = "";
            session_ = session;
            listening_ = true;
        }
        return session;
    }

    private Session refuse(String why) {
        synchronized (lock_) {
            refusal_ = why;
        }
        return null;
    }

    /** One AudioCodec's playback, told of every write to its AudioTrack. */
    final class Tap {
        /** 1 at 16 kHz, 3 at 48 kHz. */
        private final int factor_;
        private final int channels_;
        private Decimator decimator_;
        private byte[] low_ = new byte[0];
        private short[] mono_ = new short[0];
        /** Where this codec's next sample goes. */
        private long pos_;
        private int session_ = -1;
        private boolean broken_;

        Tap(int factor, int channels) {
            factor_ = factor;
            channels_ = channels;
        }

        /** Whether the writes are wanted now: only while the microphone is open. */
        boolean listening() {
            return listening_ && !broken_;
        }

        long writeStart() {
            return clock_.nanos();
        }

        // Timestamp before the blocking write, commit only the accepted frames.
        // A null packet represents padding and only advances the timeline.
        void accepted(byte[] pcm, int length, float gain, boolean trackEmpty, long start) {
            if (!listening()) return;
            try {
                int samples = pcm == null ? length / (2 * channels_) / factor_ : toMono(pcm, length);
                add(samples, gain, trackEmpty, pcm != null, start);
            } catch (Throwable e) {
                fail(e);
            }
        }

        void played(byte[] pcm, int length, float gain, boolean trackEmpty) {
            accepted(pcm, length, gain, trackEmpty, writeStart());
        }

        void silence(int bytes, boolean trackEmpty) {
            accepted(null, bytes, 1f, trackEmpty, writeStart());
        }

        private void fail(Throwable e) {
            broken_ = true;
            synchronized (lock_) {
                brokenTaps_++;
            }
            log("a playback tap failed: the echo canceller goes on without it", e);
        }

        /** Brings the bytes to 16 kHz mono in mono_; returns the samples. */
        private int toMono(byte[] pcm, int length) {
            byte[] data = pcm;
            int bytes = length - length % (2 * channels_);
            if (factor_ > 1) {
                if (decimator_ == null) {
                    decimator_ = new Decimator(factor_, channels_);
                }
                if (low_.length < bytes / factor_ + 2 * channels_) {
                    low_ = new byte[bytes / factor_ + 2 * channels_];
                }
                bytes = decimator_.process(pcm, bytes, low_);
                data = low_;
            }
            final int samples = bytes / (2 * channels_);
            if (mono_.length < samples) {
                mono_ = new short[samples];
            }
            if (channels_ == 1) {
                for (int i = 0; i < samples; i++) {
                    mono_[i] = (short) ((data[2 * i] & 0xff) | (data[2 * i + 1] << 8));
                }
            } else {
                for (int i = 0; i < samples; i++) {
                    final int left = (short) ((data[4 * i] & 0xff) | (data[4 * i + 1] << 8));
                    final int right = (short) ((data[4 * i + 2] & 0xff) | (data[4 * i + 3] << 8));
                    mono_[i] = (short) ((left + right) >> 1);
                }
            }
            return samples;
        }

        private void add(int samples, float gain, boolean trackEmpty, boolean sound, long start) {
            if (samples <= 0) {
                return;
            }
            synchronized (lock_) {
                if (!listening_ || start < epochNanos_) {
                    return;
                }
                final long now = position(start);
                if (session_ != sessionId_) {
                    // The first write of this opening of the microphone.
                    session_ = sessionId_;
                    decimator_ = null;
                    pos_ = now;
                } else if (trackEmpty) {
                    if (pos_ < now) {
                        pos_ = now;
                    }
                } else if (pos_ < now - STRAY) {
                    pos_ = now;
                    strays_++;
                }
                if (sound) {
                    // Q12, as VoiceVolume: the track's volume, 1 for most.
                    final int g = Math.max(0, Math.min(4 << 12, Math.round(gain * 4096f)));
                    for (int i = 0; i < samples; i++) {
                        final long at = pos_ + i;
                        if (at < readPos_) {
                            late_++;
                        } else if (at >= readPos_ + RING) {
                            over_ += samples - i;
                            break;
                        } else {
                            ring_[(int) (at & MASK)] += g == 4096 ? mono_[i] : (mono_[i] * g) >> 12;
                        }
                    }
                }
                pos_ += samples;
            }
        }
    }

    /** One opening of the microphone: owned by the thread that records it. */
    public final class Session {
        private final Engine engine_;
        private final DelayStore store_;
        private final int hintMs_;
        private final int[] stats_ = new int[SpeexEcho.STATS];
        private long handle_;
        private short[] ref_ = new short[0];
        private boolean started_;
        private boolean off_;
        private String why_ = "";
        private int pieces_;
        private int refusals_;
        private long busyNanos_;
        private long windowSamples_;
        private int load_;
        private int slowWindows_;
        /** The least a piece of this stretch was behind the clock: the freshest one. */
        private long lagMin_ = Long.MAX_VALUE;
        private int sinceAlign_;
        private boolean aligned_;
        private int resyncs_;
        private int refPeak_;
        private int lastRefPeak_ = -1;
        private boolean everLocked_;

        Session(Engine engine, long handle, DelayStore store, int hintMs) {
            engine_ = engine;
            handle_ = handle;
            store_ = store;
            hintMs_ = hintMs;
            stats_[SpeexEcho.STAT_DELAY_MS] = hintMs >= 0 ? hintMs : -1;
        }

        /** True while it is taking the echo out; false once it gave up (describe() says why). */
        public boolean active() {
            return !off_;
        }

        /**
         * A piece of the microphone, {@code length} bytes of 16 kHz mono
         * 16-bit little endian, as just read: the echo is taken out in place.
         */
        // A rapid reopen closes the previous session from another thread.
        // Never free its native state during process() or stats().
        public synchronized void process(byte[] piece, int length) {
            if (off_ || handle_ == 0) {
                return;
            }
            final int all = length / 2;
            final int samples = all - all % FRAME;
            if (samples <= 0) {
                return;
            }
            if (ref_.length < samples) {
                ref_ = new short[samples];
            }
            final long start = clock_.nanos();
            synchronized (lock_) {
                // This piece ended now: its first sample sits `all` before, and
                // the timeline is read LAG behind that.
                final long want = position(start) - all - LAG;
                if (!started_) {
                    started_ = true;
                    skipTo(want);
                }
                align(want - readPos_);
                for (int i = 0; i < samples; i++) {
                    final int at = (int) ((readPos_ + i) & MASK);
                    int value = ring_[at];
                    ring_[at] = 0;
                    if (value > Short.MAX_VALUE) {
                        value = Short.MAX_VALUE;
                    } else if (value < Short.MIN_VALUE) {
                        value = Short.MIN_VALUE;
                    }
                    ref_[i] = (short) value;
                    final int magnitude = value < 0 ? -value : value;
                    if (it.smg.hu.BuildConfig.DEBUG && magnitude > refPeak_) {
                        refPeak_ = magnitude;
                    }
                }
                readPos_ += samples;
                // Samples past the last whole frame (never with AudioInput's
                // pieces) go through untouched: their place is skipped too.
                skipTo(readPos_ + (all - samples));
            }
            final boolean done;
            try {
                done = engine_.process(handle_, piece, ref_, samples);
            } catch (Throwable e) {
                log("the echo canceller failed: the microphone goes on without it", e);
                turnOff("failed " + e.getClass().getSimpleName());
                return;
            }
            if (!done && ++refusals_ >= MAX_REFUSALS) {
                turnOff("refused");
                return;
            }
            busyNanos_ += clock_.nanos() - start;
            windowSamples_ += samples;
            if (++pieces_ % WINDOW == 0) {
                endWindow();
            }
        }

        /**
         * {@code lag}: how far behind the clock this piece is being read (0
         * for one read the moment it ended, more for one that waited in the
         * Honda's block or behind a busy thread; less than 0 once the place
         * was set from a piece that had waited).
         */
        private void align(long lag) {
            lagMin_ = Math.min(lagMin_, lag);
            if (++sinceAlign_ < (aligned_ ? WINDOW : FIRST_ALIGN)) {
                return;
            }
            if (!aligned_) {
                // The start: go by the freshest of the first pieces.
                skipTo(readPos_ + lagMin_);
                aligned_ = true;
            } else if (Math.abs(lagMin_) > RESYNC) {
                skipTo(readPos_ + lagMin_);
                resyncs_++;
            }
            lagMin_ = Long.MAX_VALUE;
            sinceAlign_ = 0;
        }

        /** Zeroes the timeline up to {@code pos} and reads on from there (or just steps back). */
        private void skipTo(long pos) {
            final long gap = Math.min(pos - readPos_, RING);
            for (long i = 0; i < gap; i++) {
                ring_[(int) ((readPos_ + i) & MASK)] = 0;
            }
            readPos_ = pos;
        }

        /** Once every WINDOW pieces: the load, the place against the clock, the statistics. */
        private void endWindow() {
            final long real = windowSamples_ * 1000000000L / RATE;
            load_ = real > 0 ? (int) Math.min(999, busyNanos_ * 100 / real) : 0;
            busyNanos_ = 0;
            windowSamples_ = 0;
            if (load_ > MAX_LOAD) {
                if (++slowWindows_ >= SLOW_WINDOWS) {
                    turnOff("too slow, " + load_ + "% of a core");
                    return;
                }
            } else {
                slowWindows_ = 0;
            }
            synchronized (lock_) {
                lastRefPeak_ = refPeak_;
                refPeak_ = 0;
            }
            try {
                engine_.stats(handle_, stats_);
            } catch (Throwable e) {
                turnOff("failed " + e.getClass().getSimpleName());
                return;
            }
            if (stats_[SpeexEcho.STAT_LOCKED] != 0) {
                everLocked_ = true;
            }
            if (it.smg.hu.BuildConfig.DEBUG) MicStats.onEcho(describe());
        }

        private void turnOff(String why) {
            off_ = true;
            why_ = why;
            stopListening();
            if (it.smg.hu.BuildConfig.DEBUG) MicStats.onEcho(describe());
        }

        private void stopListening() {
            synchronized (lock_) {
                if (session_ == this) {
                    listening_ = false;
                    session_ = null;
                }
            }
        }

        /**
         * The microphone closed. The delay found goes to the store for the
         * next call; the engine is freed. Safe to call twice.
         */
        public synchronized void close() {
            stopListening();
            final long handle = handle_;
            handle_ = 0;
            if (handle == 0) {
                return;
            }
            try {
                if (!off_) {
                    engine_.stats(handle, stats_);
                    final int delay = stats_[SpeexEcho.STAT_DELAY_MS];
                    if (store_ != null && delay >= 0 && delay != hintMs_
                            && stats_[SpeexEcho.STAT_LOCKED] != 0) {
                        store_.delayMs(delay);
                    }
                }
            } catch (Throwable e) {
                log("the echo canceller's delay was not kept", e);
            }
            try {
                engine_.destroy(handle);
            } catch (Throwable e) {
                log("the echo canceller was not freed", e);
            }
        }

        /**
         * For the statistics, e.g.
         * "aec delay 384 ms | echo -16 dB | match 42% | ref -14 dB | cpu 4%":
         * the delay in use ("(last call's)" until this call confirms it,
         * "(lost)" while the echo is not found there), how much of the echo
         * the filter took out, how well the two signals match at that delay,
         * the loudest of what JazzPlay played in the last second ("ref
         * silent": nothing reached the canceller), the share of one core it
         * takes; then, only if they happened: "moved x1" (the delay was found
         * anew), "ref late/over" (played sound that missed the timeline),
         * "resync" (the microphone lost samples and its place was set
         * again), "stray", "tap failed".
         */
        String describe() {
            if (off_) {
                return "aec OFF: " + why_;
            }
            final StringBuilder text = new StringBuilder("aec ");
            final int delay = stats_[SpeexEcho.STAT_DELAY_MS];
            if (delay < 0) {
                text.append("searching");
            } else {
                text.append("delay ").append(delay).append(" ms");
                if (stats_[SpeexEcho.STAT_LOCKED] == 0) {
                    text.append(everLocked_ ? " (lost)" : delay == hintMs_ ? " (last call's)" : " (?)");
                }
                if (stats_[SpeexEcho.STAT_AT_EDGE] != 0) {
                    text.append(" EDGE");
                }
            }
            text.append(" | echo -").append(stats_[SpeexEcho.STAT_ERLE_DB]).append(" dB");
            text.append(" | match ").append(stats_[SpeexEcho.STAT_SCORE_PCT]).append('%');
            text.append(" | ref ");
            if (lastRefPeak_ < 0) {
                text.append('?');
            } else if (lastRefPeak_ == 0) {
                text.append("silent");
            } else {
                text.append(MicStats.decibels(lastRefPeak_));
            }
            text.append(" | cpu ").append(load_).append('%');
            if (stats_[SpeexEcho.STAT_RELOCKS] > 0) {
                text.append(" | moved x").append(stats_[SpeexEcho.STAT_RELOCKS]);
            }
            final long late;
            final long over;
            final int strays;
            final int broken;
            synchronized (lock_) {
                late = late_;
                over = over_;
                strays = strays_;
                broken = brokenTaps_;
            }
            if (late > 0 || over > 0) {
                text.append(" | ref late ").append(late * 1000 / RATE).append(" ms over ").append(over * 1000 / RATE).append(" ms");
            }
            if (resyncs_ > 0) {
                text.append(" | resync x").append(resyncs_);
            }
            if (strays > 0) {
                text.append(" | stray x").append(strays);
            }
            if (broken > 0) {
                text.append(" | tap failed x").append(broken);
            }
            return text.toString();
        }
    }
}
