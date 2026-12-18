package it.smg.hu.manager;

import android.os.SystemClock;

import it.smg.hu.config.Settings;
import it.smg.hu.projection.InterruptionMark;
import it.smg.libs.common.Log;

/**
 * The application's own InterruptionMark, and the repair it calls for: when
 * the run before this one ended with a voice still playing, the Honda was
 * never told that the voice was over and the driver's speaker has been
 * without music since. This run says it in its place.
 */
public final class Interruptions {

    private static final String TAG = "Interruptions";

    /** Not before the application has been up this long: its own start comes first. */
    private static final long AFTER_START_MS = 5000;
    /**
     * Not before the head unit has been up this long: right after it starts
     * the Honda's sound services are still coming up, and theirs comes first.
     */
    static final long BOOT_SETTLE_MS = AutoStart.BOOT_SETTLE_MS;

    private static InterruptionMark mark_;

    private Interruptions() {
    }

    /** The mark the playback threads report to. Never null. */
    public static synchronized InterruptionMark mark() {
        if (mark_ == null) {
            InterruptionMark.Store store = null;
            try {
                final Settings settings = Settings.instance();
                if (settings != null) {
                    store = settings.interruptionStore();
                }
            } catch (RuntimeException e) {
                store = null;
            }
            if (store == null) {
                // No preferences (never in the app): kept for this run only.
                store = new InterruptionMark.Store() {
                    private boolean open_;
                    private boolean owed_;

                    @Override
                    public boolean open() {
                        return open_;
                    }

                    @Override
                    public void open(boolean open) {
                        open_ = open;
                    }

                    @Override
                    public boolean owed() {
                        return owed_;
                    }

                    @Override
                    public void owed(boolean owed) {
                        owed_ = owed;
                    }
                };
            }
            mark_ = new InterruptionMark(store);
        }
        return mark_;
    }

    /** A track on streamType is about to play. Never throws: a sound must not fail over a mark. */
    public static void onPlay(int streamType) {
        try {
            mark().onPlay(streamType);
        } catch (RuntimeException e) {
            Log.e(TAG, "mark not set", e);
        }
    }

    /** That track has been stopped and released. Never throws. */
    public static void onClosed(int streamType) {
        try {
            mark().onClosed(streamType);
        } catch (RuntimeException e) {
            Log.e(TAG, "mark not cleared", e);
        }
    }

    /** How long to wait before the repair, given how long the head unit has been up. */
    static long repairDelayMs(long elapsedSinceBootMs) {
        return Math.max(AFTER_START_MS, BOOT_SETTLE_MS - elapsedSinceBootMs);
    }

    /**
     * When the application starts, before anything plays: if the run before
     * ended with a voice open, the "over" it owes is sent, on a thread of
     * its own and after a moment.
     */
    public static void atStart() {
        final boolean owed;
        try {
            owed = mark().atStart();
        } catch (RuntimeException e) {
            Log.e(TAG, "mark not read", e);
            return;
        }
        if (!owed || !HondaPlatform.isAvailable()) {
            return;
        }
        if (Log.isWarn()) Log.w(TAG, "the last run ended with a voice still playing: the Honda was not told it was over");
        final long delay = repairDelayMs(SystemClock.elapsedRealtime());
        final Thread repair = new Thread(() -> {
            SystemClock.sleep(delay);
            final int result = HondaInterruptSound.muteOff();
            if (result == HondaInterruptSound.SENT) {
                mark().paid();
                if (Log.isWarn()) Log.w(TAG, "told now: the music should be back on the driver's speaker");
            } else if (Log.isWarn()) {
                Log.w(TAG, "could not tell it (" + result + "): tried again at the next start");
            }
        }, "ODA-interruption-repair");
        repair.setDaemon(true);
        repair.start();
    }

    /**
     * The button in Impostazioni > Prove: one "mute off" now, whatever the
     * mark says. Blocks while the service answers: call it off the main
     * thread. One of HondaInterruptSound's results.
     */
    public static int unmuteNow() {
        final int result = HondaInterruptSound.muteOff();
        if (result == HondaInterruptSound.SENT) {
            try {
                mark().paid();
            } catch (RuntimeException ignored) {
                // The command went out, which is what was asked.
            }
        }
        return result;
    }
}
