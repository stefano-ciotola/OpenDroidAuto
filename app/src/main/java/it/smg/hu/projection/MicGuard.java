package it.smg.hu.projection;

/**
 * Makes sure a recording has the Honda's microphone and not the silent
 * device its driver falls back to (MicDevice tells the story), and that the
 * microphone is never closed in the one state from which the driver does not
 * close it.
 *
 * Three moments:
 *
 * - before opening: the microphone must be free. One that is still closing
 *   (a recording of ours ended a moment ago) is waited for. One that is held
 *   awake by a recording that never ended is released through the sound
 *   server. One that is held suspended cannot be helped: released, the
 *   driver would lose it for good, and it is lost already if nobody owns it.
 *   Then no recording is opened at all: a recording on the fallback device
 *   brings silence and slows the voice output down.
 * - after opening: the recording must be on the microphone. On the fallback
 *   it is closed at once.
 * - before closing: a microphone found suspended (the head unit slept while
 *   it was recording) is first woken, which the next read does by itself.
 *
 * No Android class: the devices and the clock sit behind {@link Probe}.
 */
final class MicGuard {

    /** A recording of ours that has just been closed lets the device go within this. */
    static final long CLOSING_WAIT_MS = 400;
    /** After asking the sound server to release a recording that never ended. */
    static final long RELEASE_WAIT_MS = 600;
    /** How long the device a new recording is on may take to show. */
    static final long VERIFY_WAIT_MS = 300;
    /** How long the reads get to wake a suspended microphone before it is closed. */
    static final long WAKE_WAIT_MS = 600;
    static final long STEP_MS = 25;

    interface Probe {
        MicDevice.Pcm microphone();

        MicDevice.Pcm fallback();

        /** Asks the sound server to release the inputs left behind. False if that could not be asked. */
        boolean release();

        void pause(long ms);
    }

    /** What the microphone was found to be before opening. */
    static final class Before {
        static final int FREE = 0;
        /** Free after a recording that never ended was released. */
        static final int FREED = 1;
        /** The devices cannot be read here: nothing is known, the recording is opened as it always was. */
        static final int UNKNOWN = 2;
        /** Held by a recording that the sound server did not release. */
        static final int HELD = 3;
        /** Held suspended: nothing frees it but a restart of the head unit. */
        static final int SUSPENDED = 4;

        final int verdict;
        /** The device as last seen, for the log and the statistics. */
        final String device;
        final long waitedMs;

        Before(int verdict, String device, long waitedMs) {
            this.verdict = verdict;
            this.device = device;
            this.waitedMs = waitedMs;
        }

        /** No recording can have the microphone until the head unit restarts. */
        boolean blocked() {
            return verdict == HELD || verdict == SUSPENDED;
        }

        /** "", "freed a stuck recording", "microphone held: SUSPENDED pid 114". */
        String describe() {
            switch (verdict) {
                case FREED:
                    return "freed a stuck recording";
                case HELD:
                case SUSPENDED:
                    return "microphone held: " + device;
                default:
                    return "";
            }
        }
    }

    /** Which device a recording that has just started is on. */
    static final int ON_MICROPHONE = 0;
    static final int ON_FALLBACK = 1;
    static final int ON_UNKNOWN = 2;

    private MicGuard() {
    }

    static Before before(Probe probe) {
        MicDevice.Pcm mic = probe.microphone();
        if (!mic.known) {
            return new Before(Before.UNKNOWN, mic.describe(), 0);
        }
        if (!mic.open) {
            return new Before(Before.FREE, mic.describe(), 0);
        }
        long waited = 0;
        // Taken. A recording of ours that ended a moment ago is still letting go.
        while (waited < CLOSING_WAIT_MS) {
            probe.pause(STEP_MS);
            waited += STEP_MS;
            mic = probe.microphone();
            if (!mic.known) {
                return new Before(Before.UNKNOWN, mic.describe(), waited);
            }
            if (!mic.open) {
                return new Before(Before.FREE, mic.describe(), waited);
            }
        }
        if (mic.suspended()) {
            // Not to be released: the driver does not close a suspended
            // device, it only forgets it. It may be forgotten already.
            return new Before(Before.SUSPENDED, mic.describe(), waited);
        }
        // Awake and held: a recording that never ended (a start that hung
        // in a run of this application that is gone). The sound server can
        // end it, and awake the driver does close the device.
        if (probe.release()) {
            long since = 0;
            while (since < RELEASE_WAIT_MS) {
                probe.pause(STEP_MS);
                since += STEP_MS;
                waited += STEP_MS;
                mic = probe.microphone();
                if (!mic.known) {
                    return new Before(Before.UNKNOWN, mic.describe(), waited);
                }
                if (!mic.open) {
                    return new Before(Before.FREED, mic.describe(), waited);
                }
            }
        }
        return new Before(mic.suspended() ? Before.SUSPENDED : Before.HELD, mic.describe(), waited);
    }

    /**
     * Where a recording that has just started is. Asked only after
     * {@link #before} found the microphone free, so a microphone that is
     * open now is this recording's.
     */
    static int after(Probe probe) {
        long waited = 0;
        while (true) {
            final MicDevice.Pcm mic = probe.microphone();
            final MicDevice.Pcm fallback = probe.fallback();
            if (!mic.known || !fallback.known) {
                return ON_UNKNOWN;
            }
            if (mic.open) {
                return ON_MICROPHONE;
            }
            if (fallback.open) {
                return ON_FALLBACK;
            }
            if (waited >= VERIFY_WAIT_MS) {
                return ON_UNKNOWN;
            }
            probe.pause(STEP_MS);
            waited += STEP_MS;
        }
    }

    /**
     * Before a recorder that is still being read is closed. True when the
     * microphone can be closed safely; false when it stayed suspended for
     * all of WAKE_WAIT_MS, and closing it will leave it taken.
     */
    static boolean beforeClose(Probe probe) {
        MicDevice.Pcm mic = probe.microphone();
        long waited = 0;
        while (mic.known && mic.suspended()) {
            if (waited >= WAKE_WAIT_MS) {
                return false;
            }
            probe.pause(STEP_MS);
            waited += STEP_MS;
            mic = probe.microphone();
        }
        return true;
    }

    /** True when a sweep of the sound server's inputs is safe: no suspended microphone would be closed by it. */
    static boolean mayRelease(MicDevice.Pcm microphone) {
        return !microphone.known || !microphone.suspended();
    }
}
