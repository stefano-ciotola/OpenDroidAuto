package it.smg.hu.projection;

/**
 * Remembers, across runs of the application, whether one of the Honda's
 * interruptions was left open.
 *
 * The Honda plays Siri and the navigator on an "interruption" stream that
 * comes out of the driver's speaker alone. When a track on that stream
 * starts, the head unit's AudioTrack tells a system service
 * (InterruptSoundService) "mute on": the amplifier takes the music off the
 * driver's speaker, so the voice is heard alone there. When the track is
 * paused or stopped it says "mute off" and the music comes back. The service
 * counts: the music returns only when every "on" has had its "off".
 *
 * Both calls are made inside the application's own process. If the process
 * ends with the track playing (closed from a "not responding" dialog,
 * replaced by an update, killed), the "off" is never said, the count stays
 * up, and the driver's speaker stays without music, for the radio as well,
 * until the head unit restarts. Seen in the car on 18 December 2026.
 *
 * So a mark is kept in the preferences while a track of ours is open on an
 * interruption stream. A run that finds the mark of the run before it knows
 * an "off" is owed, and asks for it to be sent (HondaInterruptSound).
 *
 * No Android class: the preferences sit behind {@link Store}.
 */
public final class InterruptionMark {

    /** Where the marks are kept. */
    public interface Store {
        /** A track of this application is open on an interruption stream. */
        boolean open();

        void open(boolean open);

        /** A run ended with one open: a "mute off" is owed. */
        boolean owed();

        void owed(boolean owed);
    }

    /** ADA_INTERRUPT and ADA_INTERRUPT_NAVI: the streams whose tracks make the Honda say "mute on" with a count. */
    static final int STREAM_INTERRUPT = 12;
    static final int STREAM_INTERRUPT_NAVI = 15;

    private final Store store_;
    private int open_;

    public InterruptionMark(Store store) {
        store_ = store;
    }

    /** True for a stream whose tracks take the music off the driver's speaker while they play. */
    public static boolean counts(int streamType) {
        return streamType == STREAM_INTERRUPT || streamType == STREAM_INTERRUPT_NAVI;
    }

    /**
     * Once, when the application starts and before any track: a mark left
     * by the run before becomes a debt, and the mark is cleared for this
     * run. True when something is owed (from this start or an earlier one).
     */
    public synchronized boolean atStart() {
        if (store_.open()) {
            store_.owed(true);
            store_.open(false);
        }
        open_ = 0;
        return store_.owed();
    }

    /** A track on streamType is about to play. */
    public synchronized void onPlay(int streamType) {
        if (!counts(streamType)) {
            return;
        }
        if (open_++ == 0) {
            store_.open(true);
        }
    }

    /** That track has been stopped and released. */
    public synchronized void onClosed(int streamType) {
        if (!counts(streamType) || open_ <= 0) {
            return;
        }
        if (--open_ == 0) {
            store_.open(false);
        }
    }

    /** True while a "mute off" is owed for a run that ended with an interruption open. */
    public synchronized boolean owed() {
        return store_.owed();
    }

    /** The owed "mute off" has been sent. */
    public synchronized void paid() {
        store_.owed(false);
    }

    /** Tracks of this run open on an interruption stream now. */
    synchronized int openNow() {
        return open_;
    }
}
