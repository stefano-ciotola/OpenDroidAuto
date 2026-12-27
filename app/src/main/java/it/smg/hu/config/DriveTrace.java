package it.smg.hu.config;

import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.manager.StartTimeline;
import it.smg.hu.projection.AudioGate;
import it.smg.hu.projection.AudioStats;
import it.smg.hu.projection.MicStats;
import it.smg.hu.projection.VideoOutput;

/**
 * Road-test APK only. Technical events and counters, independent of global logcat,
 * the on-screen overlay and the user's production log preferences. No PCM or frames.
 */
public final class DriveTrace {
    public static final String KEY = "road_test_usb_metrics";
    private static volatile boolean enabled;
    private static volatile String written;
    public enum Status { WAITING, USB, CACHE, PARTIAL, ERROR }
    private static volatile Status status = Status.WAITING;
    private static final DriveJournal journal = new DriveJournal(
            "JazzPlay " + it.smg.hu.BuildConfig.VERSION_NAME + " USB audio | wall ms, elapsed ms, uptime ms\n");
    private static final AtomicBoolean snapshot = new AtomicBoolean();
    private static boolean started;
    private static DriveStorage storage;

    private DriveTrace() {}

    public static synchronized void configure(boolean on) {
        configure(on, null);
    }

    public static synchronized void configure(boolean on, File cache) {
        if (!it.smg.hu.BuildConfig.DEBUG && !it.smg.hu.BuildConfig.ROAD_AUDIO) return;
        enabled = on;
        if (!on) {
            written = null;
            journal.clear();
            return;
        }
        event("trace enabled");
        if (started) return;
        if (it.smg.hu.BuildConfig.ROAD_AUDIO) {
            storage = new DriveStorage(cache == null ? null : new File(cache, "jazzplay-audio-pending"));
        }
        started = true;
        Thread worker = new Thread(DriveTrace::run, "ODA-drive-log");
        worker.setDaemon(true);
        worker.start();
    }

    public static boolean enabled() { return (it.smg.hu.BuildConfig.DEBUG || it.smg.hu.BuildConfig.ROAD_AUDIO) && enabled; }
    public static Status status() { return status; }
    public static String written() { return written; }

    /** Called only on state changes, never for each frame or sample. */
    public static void event(String detail) {
        if (!enabled()) return;
        journal.add(stamp() + detail + "\n");
        snapshot.set(true);
    }

    private static String stamp() {
        return System.currentTimeMillis() + " " + SystemClock.elapsedRealtime() + " "
                + SystemClock.uptimeMillis() + " ";
    }

    private static void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        long last = -1;
        while (true) {
            try {
                if (enabled) {
                    long now = SystemClock.elapsedRealtime();
                    if (snapshot.getAndSet(false) || (VideoOutput.sessionActive() && now - last >= 10000)) {
                        last = now;
                        try {
                            sample();
                        } catch (RuntimeException | LinkageError unavailable) {
                            if (enabled) journal.add(stamp() + "stats unavailable "
                                    + unavailable.getClass().getSimpleName() + "\n");
                        }
                    }
                    if (enabled && (journal.pending() || (storage != null && storage.backlog()))) flush();
                }
            } catch (IOException | RuntimeException | LinkageError error) {
                written = null;
                status = Status.ERROR;
            }
            try {
                Thread.sleep(!enabled ? 5000 : written == null ? 3000 : 1000);
            } catch (InterruptedException done) {
                return;
            }
        }
    }

    private static void sample() {
        StringBuilder text = new StringBuilder(stamp()).append(StartTimeline.app().report());
        HondaConnectManager honda = HondaConnectManager.instance();
        if (honda != null) text.append('\n').append(honda.driveStatus());
        text.append("\nserver stuck=").append(AudioGate.app().stuck())
                .append('\n').append(AudioStats.report()).append('\n').append(MicStats.report());
        String video = VideoOutput.activeStatsReport();
        if (video != null) text.append('\n').append(video);
        if (enabled) journal.add(text.append("\n\n").toString());
    }

    private static void flush() throws IOException {
        if (storage != null) {
            File logs = DriveStorage.locate(ODALog.mountPoints());
            File file = storage.write(journal, logs, System.currentTimeMillis());
            if (file != null) {
                written = enabled ? file.getName() : null;
                status = storage.backlog() ? Status.PARTIAL : Status.USB;
            } else if (storage.offline()) {
                written = null;
                status = Status.CACHE;
            } else if (!storage.backlog() && written != null) {
                status = Status.USB;
            }
            return;
        }
        String path = Settings.instance().advanced.logDir();
        if (path == null || path.trim().isEmpty()) {
            written = null;
            return;
        }
        File base = new File(path.trim()).getCanonicalFile();
        File logs = new File(base, "logs").getCanonicalFile();
        // On this unit /mnt/sdcard is internal and usbdrive2 is a separate mount.
        // Do not create a mount point or use an internal directory as fallback.
        if (!base.equals(logs.getParentFile()) || !ODALog.verifiedUsb(base)
                || ODALog.resolveWritableLogBaseDir(base) == null) {
            written = null;
            return;
        }
        File file = journal.flush(logs, System.currentTimeMillis());
        written = enabled && file != null ? file.getName() : null;
    }
}
