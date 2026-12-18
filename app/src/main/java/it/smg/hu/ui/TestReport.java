package it.smg.hu.ui;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.config.TestGuide;
import it.smg.hu.config.TestProfiles;
import it.smg.hu.manager.StartTimeline;
import it.smg.hu.projection.AudioStats;
import it.smg.hu.projection.MicCheck;
import it.smg.hu.projection.MicStats;
import it.smg.hu.projection.OMXVideoOutput;
import it.smg.hu.projection.VideoOutput;
import it.smg.libs.common.Log;

/**
 * What a test session in the car leaves behind (Impostazioni > Prove): the
 * profile the switches are on and the answers given to the guided steps, as a
 * section of the statistics file and as a file of its own, prove-<date>.txt,
 * written at every answer with the statistics of that moment: how the last
 * voices began, what the microphone did, what the decoder measured. One file
 * tells what was tried, with what, and what the app saw meanwhile.
 */
public final class TestReport {

    private static final String TAG = "TestReport";

    private TestReport() {
    }

    private static TestProfiles.Store store() {
        final Settings settings = Settings.instance();
        return settings != null ? settings.testStore() : null;
    }

    /** "profile answer": the profile the switches are on, "custom" when they were changed by hand. */
    public static String profileWord() {
        try {
            final TestProfiles.Store store = store();
            final TestProfiles.Profile active = store != null ? TestProfiles.active(store) : null;
            return "profile " + (active != null ? active.id : "custom");
        } catch (RuntimeException e) {
            // A preference of another type than expected: the statistics go on without it.
            return "profile ?";
        }
    }

    /**
     * The profile, the microphone's and the voice's settings as they are
     * now, whether Android Auto last started with other switches than these
     * (a profile set since, which counts from the next start), whether the
     * head unit's sound server answers and the microphone can be had, the
     * last test of the microphone, and every step's answer, one per line.
     */
    public static String section() {
        try {
            final TestProfiles.Store store = store();
            if (store == null) {
                return "-";
            }
            return profileWord() + " | " + TestGuide.Conditions.of(store).describe()
                    + (TestProfiles.restartNeeded(store) ? " | NOT STARTED WITH THESE SWITCHES" : "")
                    + "\n" + soundServer()
                    + "\n" + MicCheck.lastRun()
                    + "\n" + TestGuide.summary(store, null);
        } catch (RuntimeException e) {
            return "-";
        }
    }

    /** "sound server: answering | microphone: free", or what is wrong with either. */
    private static String soundServer() {
        final it.smg.hu.projection.AudioGate gate = it.smg.hu.projection.AudioGate.app();
        return "sound server: " + (gate.stuck() ? "NOT ANSWERING (" + gate.describe() + ")" : "answering")
                + " | microphone: " + (MicCheck.microphoneBlocked() ? "BLOCKED until the head unit restarts" : "free");
    }

    /** The whole file: the tests, then the statistics as they are now. */
    static String compose(Context context) {
        final String video = VideoOutput.activeStatsReport();
        return "JazzPlay " + versionName(context) + " - "
                + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                + "\n\n== Prove ==\n" + section()
                + "\n\n== Video ==\npreset " + OMXVideoOutput.activePreset() + "\n"
                + (video != null ? video : "-") + "\n" + StartTimeline.app().report()
                + "\n\n== Audio ==\n" + AudioStats.report() + "\n" + MicStats.report() + "\n";
    }

    private static String versionName(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return "?";
        }
    }

    /**
     * Writes the file off the main thread, next to the statistics (on the USB
     * stick when the logs go there). With toast, says where it went.
     */
    public static void save(Context context, final boolean toast) {
        final Context app = context.getApplicationContext();
        final String content;
        try {
            content = compose(app);
        } catch (RuntimeException e) {
            Log.w(TAG, "test results not composed", e);
            return;
        }
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            final File file = StatsSnapshot.save(app, content, "prove");
            if (Log.isInfo()) Log.i(TAG, file != null ? "results in " + file : "results not saved");
            if (toast) {
                main.post(() -> Toast.makeText(app, file != null
                        ? app.getString(R.string.stats_saved, file.getAbsolutePath())
                        : app.getString(R.string.stats_save_failed), Toast.LENGTH_LONG).show());
            }
        }, "ODA-test-save").start();
    }
}
