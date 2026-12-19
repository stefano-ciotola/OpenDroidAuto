package it.smg.hu.projection;

/**
 * One owner from Honda voice preparation through recorder release. The phone
 * and the local test have separate AudioInput objects but share one input.
 * A timeout only ends the caller's wait. Android can still own the hardware.
 */
final class MicOpener {
    static final long OPEN_TIMEOUT_MS = 1500;
    static final long RETRY_PAUSE_MS = 450;
    static final int MAX_ATTEMPTS = 2;

    // startVR returning does not mean the DSP has finished changing modes.
    // Leave a margin before the first read (the 17 Dec stall followed at 50 ms).
    static final long DSP_SETTLE_MS = 300;

    static final Slot APP = new Slot();

    static final class Slot {
        private MicOpener owner;
        private boolean pending;

        synchronized boolean acquire(MicOpener opener) {
            if (owner != null || pending) return false;
            owner = opener;
            return true;
        }

        synchronized void release(MicOpener opener) {
            if (owner == opener) owner = null;
        }

        synchronized void pending(boolean value) {
            pending = value;
        }

        synchronized boolean pending() {
            return pending;
        }
    }

    // Same size as the working capture path before 16 December. This is
    // independent of the 20 ms frames passed to the echo canceller.
    static int recordBufferBytes(int minBuffer) {
        return 4 * minBuffer;
    }

    /** The recorder, as this needs it. */
    interface Device {
        /** Voice mode result, before AudioRecord. */
        default String prepare() { return "off"; }
        default void finish() {}
        default boolean cancelled() { return false; }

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
        /** The worker was still in Android when our wait ended. */
        final boolean stuck;

        Result(Object recorder, String failure, int attempts, boolean stuck) {
            this.recorder = recorder;
            this.failure = failure;
            this.attempts = attempts;
            this.stuck = stuck;
        }

        /**
         * For the statistics: "" for a plain opening, "2nd try" for one that
         * was refused once, or why it failed ("state 1 x2", "open timeout").
         */
        String describe() {
            if (recorder != null) {
                return attempts <= 1 ? "" : "2nd try";
            }
            if (stuck) {
                return "open timeout";
            }
            return attempts > 1 ? failure + " x" + attempts : failure;
        }
    }

    private final Device device_;
    private final long openTimeoutMs_;

    private final Slot slot_;
    private boolean reserved_;

    MicOpener(Device device, Slot slot, long timeoutMs) {
        device_ = device;
        slot_ = slot;
        openTimeoutMs_ = timeoutMs;
    }

    MicOpener(Device device) {
        this(device, OPEN_TIMEOUT_MS);
    }

    /** With another wait, for the tests. */
    MicOpener(Device device, long openTimeoutMs) {
        this(device, new Slot(), openTimeoutMs);
    }

    /** One try, on its own thread. */
    private final class Attempt implements Runnable {
        private Outcome outcome_;
        private boolean abandoned_;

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
            if (orphan) {
                // Nobody waits for it any more: do not leave it recording.
                try {
                    if (outcome.recorder != null) device_.close(outcome.recorder);
                } finally {
                    slot_.pending(false);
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
            slot_.pending(true);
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
        if (!slot_.acquire(this)) {
            return new Result(null, "input busy", 0, slot_.pending());
        }
        reserved_ = true;
        boolean handedOff = false;
        try {
            final String mode = device_.prepare();
            // The Honda can return -1 for startVR while ordinary capture
            // still works. A returned refusal differs from a pending switch.
            if ("ecnc ok".equals(mode) || mode.startsWith("ecnc failed ret ")) {
                device_.pause(DSP_SETTLE_MS);
            } else if (!"off".equals(mode) && !"bt ok".equals(mode)) {
                // Starting while the DSP is still switching can strand startRecording.
                return new Result(null, mode, 0, false);
            }
            final Result result = attempts();
            handedOff = result.recorder != null;
            return result;
        } finally {
            if (!handedOff) finish();
        }
    }

    /** Called after release on success, or here on every failed opening. */
    void finish() {
        if (!reserved_) return;
        reserved_ = false;
        try {
            device_.finish();
        } finally {
            slot_.release(this);
        }
    }

    private Result attempts() {
        String failure = "?";
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            if (device_.cancelled()) return new Result(null, "cancelled", attempt - 1, false);
            final Attempt running = new Attempt();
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
