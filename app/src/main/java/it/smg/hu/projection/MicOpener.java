package it.smg.hu.projection;

/**
 * Opens the microphone without ever getting stuck with it.
 *
 * On this head unit an opening can go wrong in two ways that the plain
 * "create, start, check" does not survive (a fault of Android 4.0's sound
 * server with this audio driver):
 *
 * - the start never returns: the thread that asked is lost, and from then on
 *   the microphone is "in use" for every application until the head unit
 *   restarts. It happened in the car on 17 December 2026;
 * - the start is refused at once, because such a stuck recording, of this
 *   application or of one that is gone, is still there.
 *
 * So each opening runs on a thread of its own and is waited for with a limit.
 * One that does not come back in time is given up: the session goes on
 * without a microphone and says so. One that is refused is tried once more
 * after a moment (someone may just be closing). What happened ends up in the
 * statistics either way.
 *
 * Nothing here asks the sound server to let go of a recording any more. It
 * did (17 and 18 December 2026): released hours later, the Honda's driver
 * lost a microphone that had gone to sleep, and every recording after it
 * landed on a device without one; and on a sound server that had stopped
 * answering the request itself never came back. A microphone that hangs
 * stays out until the head unit restarts, and nothing else is touched.
 *
 * No Android class here: the recorder sits behind {@link Device}, so the
 * sequence is tested on a PC.
 */
final class MicOpener {

    /**
     * How long one opening may take. In the car it took 80 to 170 ms (17
     * December 2026, thirty openings), so one that is not back by now is
     * stuck.
     */
    static final long OPEN_TIMEOUT_MS = 1500;
    /**
     * Before the second try of an opening that was refused. Long enough for
     * the voice that starts with the microphone to have opened its own
     * output (a quarter of a second after it starts, when its first sound
     * has filled the track): an output that opens while a recording starts
     * is the likeliest thing an opening hangs on (the one of 17 December
     * did; it is not proven to be the cause).
     */
    static final long RETRY_PAUSE_MS = 450;
    /** Openings tried at most. */
    static final int MAX_ATTEMPTS = 2;

    /**
     * AudioRecord's own buffer, in seconds of sound and at most in bytes. It
     * is only a margin (the recording thread empties it as it fills), but on
     * this head unit a big one is also what keeps a start from hanging: each
     * read of the microphone that brings nothing while the recording starts
     * uses up a piece of it, and when it is full the start never returns.
     * With the one second it had, eight empty reads - 0.4 s of the Honda's
     * sound chip changing mode - were enough. The sound server gives each
     * application 1 MB for all its buffers, hence the limit.
     */
    static final int RECORD_BUFFER_SECONDS = 8;
    static final int RECORD_BUFFER_MAX_BYTES = 256 * 1024;

    /** The bytes AudioRecord's own buffer gets: whole frames, never under four minimum buffers. */
    static int recordBufferBytes(int minBuffer, int rate, int channels, int sampleBytes) {
        final int frame = Math.max(1, channels) * Math.max(1, sampleBytes);
        final long wanted = (long) RECORD_BUFFER_SECONDS * rate * frame;
        final long bytes = Math.max(Math.min(wanted, RECORD_BUFFER_MAX_BYTES), 4L * minBuffer);
        return (int) (bytes - bytes % frame);
    }

    /** The recorder, as this needs it. */
    interface Device {
        /**
         * Creates a recorder and starts it. Never null: either
         * {@link Outcome#recorder} is recording, or {@link Outcome#failure}
         * says why not ("state 1", "init", "config"...). May not return at
         * all (the fault above), hence the thread.
         */
        Outcome open();

        /** Stops and releases a recorder that {@link #open} returned and nobody wants any more. */
        void close(Object recorder);

        void pause(long ms);
    }

    static final class Outcome {
        final Object recorder;
        final String failure;

        private Outcome(Object recorder, String failure) {
            this.recorder = recorder;
            this.failure = failure;
        }

        static Outcome recording(Object recorder) {
            return new Outcome(recorder, "");
        }

        static Outcome failed(String why) {
            return new Outcome(null, why == null || why.isEmpty() ? "?" : why);
        }
    }

    /** What an opening came to. */
    static final class Result {
        /** The recorder, recording; null if the microphone could not be opened. */
        final Object recorder;
        /** Why the last try failed; empty when it did not. */
        final String failure;
        /** Tries made, 1 when the first one worked. */
        final int attempts;
        /** A try never came back: only a restart of the head unit frees the microphone. */
        final boolean stuck;

        Result(Object recorder, String failure, int attempts, boolean stuck) {
            this.recorder = recorder;
            this.failure = failure;
            this.attempts = attempts;
            this.stuck = stuck;
        }

        /**
         * For the statistics: "" for a plain opening, "2nd try" for one that
         * was refused once, or why it failed ("state 1 x2", "STUCK in the
         * Honda's sound server").
         */
        String describe() {
            if (recorder != null) {
                return attempts <= 1 ? "" : "2nd try";
            }
            if (stuck) {
                return "STUCK in the Honda's sound server";
            }
            return attempts > 1 ? failure + " x" + attempts : failure;
        }
    }

    private final Device device_;
    private final long openTimeoutMs_;

    MicOpener(Device device) {
        this(device, OPEN_TIMEOUT_MS);
    }

    /** With another wait, for the tests. */
    MicOpener(Device device, long openTimeoutMs) {
        device_ = device;
        openTimeoutMs_ = openTimeoutMs;
    }

    /** One try, on its own thread. */
    private static final class Attempt implements Runnable {
        private final Device device_;
        private Outcome outcome_;
        private boolean abandoned_;

        Attempt(Device device) {
            device_ = device;
        }

        @Override
        public void run() {
            Outcome outcome;
            try {
                outcome = device_.open();
                if (outcome == null) {
                    outcome = Outcome.failed("null");
                }
            } catch (Throwable e) {
                outcome = Outcome.failed(e.getClass().getSimpleName());
            }
            final boolean orphan;
            synchronized (this) {
                orphan = abandoned_;
                outcome_ = outcome;
                notifyAll();
            }
            if (orphan && outcome.recorder != null) {
                // Nobody waits for it any more: do not leave it recording.
                try {
                    device_.close(outcome.recorder);
                } catch (Throwable ignored) {
                }
            }
        }

        /** The outcome, or null if it does not come within {@code ms}. */
        synchronized Outcome await(long ms) {
            final long deadline = System.nanoTime() + ms * 1000000L;
            while (outcome_ == null) {
                final long left = (deadline - System.nanoTime()) / 1000000L;
                if (left <= 0) {
                    break;
                }
                try {
                    wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return outcome_;
        }

        /** Gives up on it; true if it had not come back (it will close what it opens, if it ever does). */
        synchronized boolean abandon() {
            if (outcome_ != null) {
                return false;
            }
            abandoned_ = true;
            return true;
        }

        synchronized Outcome outcome() {
            return outcome_;
        }
    }

    /** True for a failure that another try can get past. */
    static boolean worthRetrying(String failure) {
        // "state N": the start was refused (an input is already active).
        // "init": the input could not be opened. "start": the recorder threw.
        // The rest (wrong settings) would fail the same way again.
        return failure.startsWith("state") || failure.equals("init") || failure.equals("start");
    }

    Result open() {
        String failure = "?";
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            final Attempt running = new Attempt(device_);
            final Thread thread = new Thread(running, "ODA-MicOpen");
            thread.setDaemon(true);
            thread.start();
            Outcome outcome = running.await(openTimeoutMs_);
            if (outcome == null) {
                // The start hangs inside the sound server. Nothing to be done
                // from here: if it ever comes back, it closes what it opened.
                if (running.abandon()) {
                    return new Result(null, "stuck", attempt, true);
                }
                outcome = running.outcome();
            }
            if (outcome.recorder != null) {
                return new Result(outcome.recorder, "", attempt, false);
            }
            failure = outcome.failure;
            if (attempt == MAX_ATTEMPTS || !worthRetrying(failure)) {
                return new Result(null, failure, attempt, false);
            }
            // Refused: whoever has the microphone may be about to let go.
            device_.pause(RETRY_PAUSE_MS);
        }
        return new Result(null, failure, MAX_ATTEMPTS, false);
    }
}
