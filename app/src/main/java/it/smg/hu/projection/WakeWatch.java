package it.smg.hu.projection;

/**
 * Tells whether a recording has read enough since the head unit last woke
 * up for its device to be closed safely.
 *
 * The Honda's sound driver does not close a device that is still in the
 * "suspended" state the kernel leaves it in when the head unit goes to
 * sleep: it skips the close and forgets the device, which then stays taken
 * until the head unit restarts, and every recording after it lands on a
 * device without a microphone (17 December 2026). A read wakes the device;
 * a recording closed in the very moment the head unit wakes up (the car
 * switched off during a call, the session ended at the next start) has not
 * read yet.
 *
 * The head unit's two clocks tell a sleep: the one that stops while it
 * sleeps falls behind the one that does not. So: each read notes how far
 * behind it is, and the recording is safe to close when it has not slept
 * since the last read and has made a few reads since the last time it had.
 *
 * No Android class: the caller passes the time asleep (elapsedRealtime
 * minus uptimeMillis).
 */
final class WakeWatch {

    /** The clocks drift apart by this much: the head unit slept. A read between two clock readings never does. */
    static final long SLEPT_STEP_MS = 500;
    /** Reads of new sound after a wake-up before the device is surely awake (20 ms each; the Honda's period is 85 ms). */
    static final int FRESH_READS = 8;

    private long sleptAtRead_;
    private int fresh_;

    /** A recording has just started: its device was opened awake. */
    synchronized void onStart(long sleptMs) {
        sleptAtRead_ = sleptMs;
        fresh_ = FRESH_READS;
    }

    /** A read brought sound. */
    synchronized void onRead(long sleptMs) {
        if (sleptMs - sleptAtRead_ >= SLEPT_STEP_MS) {
            // The first one since a sleep: it may be sound from before.
            fresh_ = 0;
        } else if (fresh_ < FRESH_READS) {
            fresh_++;
        }
        sleptAtRead_ = sleptMs;
    }

    /** True when the device can be closed: no sleep since the last read, and enough reads since the last wake-up. */
    synchronized boolean awake(long sleptMs) {
        return sleptMs - sleptAtRead_ < SLEPT_STEP_MS && fresh_ >= FRESH_READS;
    }
}
