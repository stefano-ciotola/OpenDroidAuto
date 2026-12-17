package it.smg.hu.projection;

/**
 * Opens the microphone without ever getting stuck with it.
 *
 * On this head unit an opening can go wrong in two ways that the plain
 * "create, start, check" does not survive (see AudioServerRepair for the
 * reason, a fault of Android 4.0's sound server with this audio driver):
 *
 * - the start never returns: the thread that asked is lost, and from then on
 *   the microphone is "in use" for every application until the head unit
 *   restarts. It happened in the car on 17 December 2026, with the Honda's
 *   voice mode switched on just before the recording started;
 * - the start is refused at once, because such a stuck recording, of this
 *   application or of one that is gone, is still there.
 *
 * So each opening runs on a thread of its own and is waited for with a limit.
 * One that does not come back in time is freed by asking the sound server to
 * release the newest inputs, and tried again. One that is refused is tried
 * again after a moment (someone may just be closing), then after releasing
 * what an earlier run may have left behind, further back. What happened ends
 * up in the statistics either way.
 *
 * No Android class here: the recorder and the sound server sit behind
 * {@link Device}, so the sequence is tested on a PC.
 */
final class MicOpener {

    /**
     * How long one opening may take. In the car it took 80 to 170 ms (17
     * December 2026, thirty openings), so one that is not back by now is
     * stuck: the sooner it is freed, the less of what the driver says is lost.
     */
    static final long OPEN_TIMEOUT_MS = 1500;
    /** How long a stuck opening gets to come back once the sound server was asked to let go. */
    static final long RELEASE_WAIT_MS = 1000;
    /**
     * Before the second try of an opening that was refused. Long enough for
     * the voice that starts with the microphone to have opened its own
     * output (a quarter of a second after it starts, when its first sound
     * has filled the track): an output that opens while a recording starts
     * is the likeliest thing an opening hangs on (the one of 17 December
     * did; it is not proven to be the cause).
     */
    static final long RETRY_PAUSE_MS = 450;
    /** After asking the sound server to release inputs, before trying again. */
    static final long SETTLE_MS = 100;
    /** Openings tried at most. */
    static final int MAX_ATTEMPTS = 3;
    /** Handles to go back for an opening of ours that hangs: its input is among the newest. */
    static final int NEAR_SPAN = 64;
    /** Handles to go back for an input someone left behind earlier (each sound played since took one). */
    static final int WIDE_SPAN = 4096;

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

    /** The recorder and the sound server, as this needs them. */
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

        /**
         * Asks the sound server to release the inputs among its {@code span}
         * newest handles. False if that could not be asked.
         */
        boolean release(int span);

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
        /** Tries that did not come back in time. */
        final int hangs;
        /** Times the sound server was asked to release inputs. */
        final int releases;
        /** A try never came back, even after the release: only a restart of the head unit frees the microphone. */
        final boolean stuck;

        Result(Object recorder, String failure, int attempts, int hangs, int releases, boolean stuck) {
            this.recorder = recorder;
            this.failure = failure;
            this.attempts = attempts;
            this.hangs = hangs;
            this.releases = releases;
            this.stuck = stuck;
        }

        /**
         * For the statistics: "" for a plain opening, else what it took
         * ("2nd try", "freed a stuck recording, 3rd try", "hung, freed, 2nd
         * try") or why it failed ("state 1 x3, release x1", "STUCK in the
         * Honda's sound server").
         */
        String describe() {
            final StringBuilder text = new StringBuilder();
            if (recorder != null) {
                if (attempts <= 1 && hangs == 0) {
                    return "";
                }
                if (hangs > 0) {
                    text.append("hung, freed");
                } else if (releases > 0) {
                    text.append("freed a stuck recording");
                }
                if (attempts > 1) {
                    if (text.length() > 0) {
                        text.append(", ");
                    }
                    text.append(attempts == 2 ? "2nd" : attempts + "rd").append(" try");
                }
                return text.toString();
            }
            if (stuck) {
                return "STUCK in the Honda's sound server";
            }
            text.append(failure);
            if (attempts > 1) {
                text.append(" x").append(attempts);
            }
            if (hangs > 0 && !failure.equals("hung")) {
                text.append(", hung x").append(hangs);
            }
            if (releases > 0) {
                text.append(", release x").append(releases);
            }
            return text.toString();
        }
    }

    private final Device device_;
    private final long openTimeoutMs_;
    private final long releaseWaitMs_;

    MicOpener(Device device) {
        this(device, OPEN_TIMEOUT_MS, RELEASE_WAIT_MS);
    }

    /** With other waits, for the tests. */
    MicOpener(Device device, long openTimeoutMs, long releaseWaitMs) {
        device_ = device;
        openTimeoutMs_ = openTimeoutMs;
        releaseWaitMs_ = releaseWaitMs;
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
        // "hung": it did not come back until its input was released. The rest
        // (wrong settings) would fail the same way again.
        return failure.startsWith("state") || failure.equals("init") || failure.equals("start")
                || failure.equals("hung");
    }

    private void close(Object recorder) {
        try {
            device_.close(recorder);
        } catch (Throwable ignored) {
            // It was dead already.
        }
    }

    Result open() {
        int hangs = 0;
        int releases = 0;
        String failure = "?";
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            final Attempt running = new Attempt(device_);
            final Thread thread = new Thread(running, "ODA-MicOpen");
            thread.setDaemon(true);
            thread.start();
            Outcome outcome = running.await(openTimeoutMs_);
            if (outcome == null) {
                // The start hangs inside the sound server. Its input is one
                // of the newest: have it released, the start then returns.
                hangs++;
                if (device_.release(NEAR_SPAN)) {
                    releases++;
                    outcome = running.await(releaseWaitMs_);
                }
                if (outcome == null && running.abandon()) {
                    return new Result(null, "stuck", attempt, hangs, releases, true);
                }
                outcome = running.outcome();
                if (outcome.recorder != null) {
                    // Not to be believed: Android 4.0 answers "started" to a
                    // start it has just given up (a slip in its RecordThread::
                    // start, which returns the wrong variable), and this
                    // recorder's input was released under it either way.
                    close(outcome.recorder);
                    outcome = Outcome.failed("hung");
                }
            }
            if (outcome.recorder != null) {
                return new Result(outcome.recorder, "", attempt, hangs, releases, false);
            }
            failure = outcome.failure;
            if (attempt == MAX_ATTEMPTS || !worthRetrying(failure)) {
                return new Result(null, failure, attempt, hangs, releases, false);
            }
            if (hangs > 0) {
                // Freed just now: let the server finish closing it.
                device_.pause(SETTLE_MS);
            } else if (attempt == 1) {
                // Refused: whoever has the microphone may be about to let go.
                device_.pause(RETRY_PAUSE_MS);
            } else {
                // Refused twice: an input left behind, by an earlier run of
                // this application or by another one that hung the same way.
                if (device_.release(WIDE_SPAN)) {
                    releases++;
                }
                device_.pause(SETTLE_MS);
            }
        }
        return new Result(null, failure, MAX_ATTEMPTS, hangs, releases, false);
    }
}
