package it.smg.hu.projection;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import it.smg.hu.R;
import it.smg.hu.ui.UserNotice;
import it.smg.libs.common.Log;

/**
 * Asks the head unit's sound server one harmless question when Android Auto
 * starts ("is music playing?"), so that a server which has stopped answering
 * is known before the phone's first sound, not after it.
 *
 * The question goes through AudioGate like every other call that may not
 * come back: if it is still out after AudioGate.STUCK_MS no track and no
 * recording is started after it, and the driver is told why there is no
 * sound. On a head unit that is well it is back in a millisecond and
 * changes nothing.
 */
public final class AudioProbe {

    private static final String TAG = "AudioProbe";

    private AudioProbe() {
    }

    public static void atSessionStart(Context context) {
        final AudioGate gate = AudioGate.app();
        if (context == null || gate.stuck()) {
            // Known already: not one more call after the ones that wait.
            return;
        }
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        final Thread probe = new Thread(() -> {
            final Object call = gate.enter("probe");
            try {
                final AudioManager manager = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
                if (manager != null) {
                    manager.isMusicActive();
                }
            } catch (Throwable e) {
                Log.e(TAG, "probe failed", e);
            } finally {
                gate.leave(call);
            }
        }, "ODA-audio-probe");
        probe.setDaemon(true);
        probe.start();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (gate.stuck() && gate.tellOnce()) {
                Log.e(TAG, "the head unit's sound server does not answer (" + gate.describe() + "): no sound until it is restarted");
                UserNotice.show(R.string.audio_stuck_toast);
            }
        }, AudioGate.STUCK_MS + 250);
    }
}
