package it.smg.hu.projection;

import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Which output streams have a track open, and since when each has had none.
 * The Honda switches its interruption channel as the first track starts on
 * it and back after the last one stops (VoiceHold): the beeps that measure
 * how long the switch takes (VoiceChannelTest) mean something only if the
 * channel was closed, and had been for a while, when they began.
 *
 * Counted by whoever opens the tracks (AudioCodec, VoiceChannelTest); no
 * Android classes, the clock is passed in.
 */
public final class StreamUse {

    /** Stream types are small numbers, the Honda's own included; anything else is not counted. */
    static final int STREAMS = 64;
    /** Never closed since the app started: as quiet as can be. */
    public static final long ALWAYS = Long.MAX_VALUE;

    private static final StreamUse APP = new StreamUse();

    private final AtomicIntegerArray open_ = new AtomicIntegerArray(STREAMS);
    /** uptime ms of the last close, 0 for never. */
    private final AtomicLongArray closedAt_ = new AtomicLongArray(STREAMS);

    StreamUse() {
    }

    public static StreamUse app() {
        return APP;
    }

    private static boolean counted(int stream) {
        return stream >= 0 && stream < STREAMS;
    }

    /** A track opened on stream. */
    public void opened(int stream) {
        if (counted(stream)) {
            open_.incrementAndGet(stream);
        }
    }

    /** A track on stream was released, at nowMs. */
    public void closed(int stream, long nowMs) {
        if (!counted(stream)) {
            return;
        }
        // Stamped before the count goes down: nobody sees "no track" with the old time.
        closedAt_.set(stream, Math.max(1, nowMs));
        if (open_.decrementAndGet(stream) < 0) {
            // A close without its open: counted from nothing again rather than below it.
            open_.compareAndSet(stream, -1, 0);
        }
    }

    /** Tracks open on stream now. */
    public int open(int stream) {
        return counted(stream) ? Math.max(0, open_.get(stream)) : 0;
    }

    /**
     * For how long stream has had no track, at nowMs: 0 while one is open,
     * ALWAYS when none was ever closed on it.
     */
    public long quietFor(int stream, long nowMs) {
        if (!counted(stream)) {
            return ALWAYS;
        }
        if (open_.get(stream) > 0) {
            return 0;
        }
        final long closed = closedAt_.get(stream);
        return closed == 0 ? ALWAYS : Math.max(0, nowMs - closed);
    }

    /**
     * How long to wait, at nowMs, before stream has been quiet for quietMs:
     * 0 when it has, -1 while a track is still open (nobody knows for how
     * long).
     */
    public long waitFor(int stream, long quietMs, long nowMs) {
        if (open(stream) > 0) {
            return -1;
        }
        final long quiet = quietFor(stream, nowMs);
        return quiet >= quietMs ? 0 : quietMs - quiet;
    }
}
