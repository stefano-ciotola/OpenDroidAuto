package it.smg.hu.projection;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps this application from piling calls onto a sound server that has
 * stopped answering.
 *
 * On 18 December 2026, after a restart, the head unit's sound server did not
 * answer: every call into it (the size of a buffer, a new track) waited for
 * ever. Each sound the phone started made a new thread that waited too, the
 * waiting calls used up the server's own threads, the video decoder lives in
 * the same server and stopped with them, and then the screens stopped
 * answering.
 *
 * So every call that goes to the sound server and may not come back is
 * counted here, from the moment it leaves to the moment it is back. While
 * one has been out for longer than STUCK_MS nothing new is started: a sound
 * is dropped, the microphone is refused, and the driver is told once. When
 * that call comes back the gate opens by itself.
 *
 * It does nothing to the sound server: it only keeps count of our own calls.
 *
 * No Android class but the clock of the app's own instance.
 */
public final class AudioGate {

    interface Clock {
        long nowMs();
    }

    /**
     * A call into the sound server takes milliseconds, a track that opens
     * badly a second or two: one that is still out after this is not coming
     * back soon.
     */
    static final long STUCK_MS = 4000;

    private static final class Call {
        final String what;
        final long sinceMs;

        Call(String what, long sinceMs) {
            this.what = what;
            this.sinceMs = sinceMs;
        }
    }

    private static final AudioGate APP = new AudioGate(new Clock() {
        @Override
        public long nowMs() {
            return SystemClock.uptimeMillis();
        }
    });

    private final Clock clock_;
    private final List<Call> out_ = new ArrayList<>();
    /** The driver was told about the spell that is on now. */
    private boolean told_;

    AudioGate(Clock clock) {
        clock_ = clock;
    }

    /** The one the app uses. */
    public static AudioGate app() {
        return APP;
    }

    /** A call leaves for the sound server: what this returns goes to leave() when it is back. */
    public Object enter(String what) {
        final Call call = new Call(what == null ? "" : what, clock_.nowMs());
        synchronized (out_) {
            out_.add(call);
        }
        return call;
    }

    /** The call is back, well or not. Twice, or with something else, does nothing. */
    public void leave(Object call) {
        synchronized (out_) {
            out_.remove(call);
            if (out_.isEmpty()) {
                told_ = false;
            }
        }
    }

    /** True while a call has been out for longer than STUCK_MS: nothing new should be started. */
    public boolean stuck() {
        synchronized (out_) {
            return oldestStuck(clock_.nowMs()) != null;
        }
    }

    /**
     * True the first time it is asked during a spell of stuck(): the caller
     * tells the driver, once, and not again until every call has come back
     * and another one hangs.
     */
    public boolean tellOnce() {
        synchronized (out_) {
            if (told_ || oldestStuck(clock_.nowMs()) == null) {
                return false;
            }
            told_ = true;
            return true;
        }
    }

    /** "speech open, out for 12 s (2 calls waiting)" for the log and the statistics; empty when nothing is stuck. */
    public String describe() {
        synchronized (out_) {
            final long now = clock_.nowMs();
            final Call oldest = oldestStuck(now);
            if (oldest == null) {
                return "";
            }
            return oldest.what + ", out for " + (now - oldest.sinceMs) / 1000 + " s"
                    + (out_.size() > 1 ? " (" + out_.size() + " calls waiting)" : "");
        }
    }

    /** Calls out now, stuck or not. */
    int waiting() {
        synchronized (out_) {
            return out_.size();
        }
    }

    private Call oldestStuck(long now) {
        Call oldest = null;
        for (Call call : out_) {
            if (now - call.sinceMs >= STUCK_MS && (oldest == null || call.sinceMs < oldest.sinceMs)) {
                oldest = call;
            }
        }
        return oldest;
    }
}
