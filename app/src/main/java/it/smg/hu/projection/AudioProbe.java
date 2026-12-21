package it.smg.hu.projection;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import it.smg.libs.common.Log;

/**
 * Asks the head unit's sound server one harmless question ("is music
 * playing?"), so that a server which has stopped answering is known before
 * the phone's first sound, not after it.
 *
 * Asked twice: once before any session, a while after the application has
 * started, and once when Android Auto starts. On 18 December 2026 the
 * server was found not answering at the first sound of a session, and that
 * log alone could not tell whether it had stopped before the session or
 * because of it (before, it turned out: an earlier session, in no log, had
 * run since the restart). The first question tells: its answer, and how
 * long it took, is in the log.
 *
 * Each question goes through AudioGate like every other call that may not
 * come back: if it is still out after AudioGate.STUCK_MS no track and no
 * recording is started after it, and the driver is told why there is no
 * sound. On a head unit that is well it is back in a millisecond and
 * changes nothing.
 */
public final class AudioProbe {

    private static final String TAG = "AudioProbe";

    /** The first question, not before the application has been up this long: its own start comes first. */
    static final long AFTER_APP_START_MS = 10_000;
    /**
     * And, on a head unit that has only just started, this long before a
     * start that waits for it to settle (AutoStart.BOOT_SETTLE_MS) may go:
     * late enough for the Honda's own services to be up, early enough for
     * the answer to be known when Android Auto starts.
     */
    static final long BEFORE_SETTLED_MS = 15_000;

    /** A question has been asked in this run: the one before any session is not needed any more. */
    private static volatile boolean asked_;
    private static volatile long answeredAt_ = -1;
    private static volatile boolean pending_;
    private static long lastAttempt_ = -1;

    static boolean freshAnswer(long requested, long answered) {
        return answered >= requested && answered - requested < 5000;
    }

    private static boolean recent() {
        long at = answeredAt_;
        return at >= 0 && freshAnswer(at, SystemClock.elapsedRealtime());
    }

    /** Never block the UI or stack probes if the media service hangs. */
    public static boolean readyForStart(Context app, Runnable recheck) {
        if (AudioGate.app().stuck() || pending_) return false;
        if (recent()) return true;
        ask(app, "USB ready", recheck);
        return false;
    }

    private AudioProbe() {
    }

    /** How long after the application's start the first question is asked, the head unit still having settleLeftMs to settle. */
    static long firstQuestionDelayMs(long settleLeftMs) {
        return Math.max(AFTER_APP_START_MS, settleLeftMs - BEFORE_SETTLED_MS);
    }

    /** When the application starts: the question is asked later, once, unless a session has asked it first. */
    public static void atAppStart(Context context, long settleLeftMs) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!asked_) {
                ask(app, "before any session");
            }
        }, firstQuestionDelayMs(settleLeftMs));
    }

    public static void atSessionStart(Context context) {
        if (context == null) {
            return;
        }
        ask(context.getApplicationContext() != null ? context.getApplicationContext() : context, "session start");
    }

    private static void ask(Context app, String when) {
        ask(app, when, null);
    }

    private static synchronized void ask(final Context app, final String when, final Runnable recheck) {
        long now = SystemClock.elapsedRealtime();
        if (pending_ || recent() || (lastAttempt_ >= 0 && now - lastAttempt_ < 1000)) return;
        final AudioGate gate = AudioGate.app();
        if (gate.stuck()) {
            // Known already: not one more call after the ones that wait.
            return;
        }
        asked_ = true;
        lastAttempt_ = now;
        pending_ = true;
        final Handler main = new Handler(Looper.getMainLooper());
        final Thread probe = new Thread(() -> {
            final long askedAt = SystemClock.uptimeMillis();
            final Object call = gate.enter("probe");
            try {
                final AudioManager manager = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
                if (manager != null) {
                    manager.isMusicActive();
                    // A reply after deep sleep must not validate the next drive.
                    long answered = SystemClock.elapsedRealtime();
                    if (freshAnswer(now, answered)) answeredAt_ = answered;
                }
                final long took = SystemClock.uptimeMillis() - askedAt;
                if (took >= AudioGate.STUCK_MS) {
                    Log.w(TAG, "sound server asked (" + when + "): answered only after " + took + " ms");
                } else if (Log.isInfo()) {
                    Log.i(TAG, "sound server asked (" + when + "): answered in " + took + " ms");
                }
            } catch (Throwable e) {
                Log.e(TAG, "probe failed", e);
            } finally {
                gate.leave(call);
                pending_ = false;
                if (recheck != null && recent()) main.post(recheck);
            }
        }, "ODA-audio-probe");
        probe.setDaemon(true);
        probe.start();
        main.postDelayed(() -> {
            if (gate.stuck()) {
                Log.e(TAG, "sound server asked (" + when + "): no answer");
                StuckReport.tell();
            }
        }, AudioGate.STUCK_MS + 250);
    }
}
