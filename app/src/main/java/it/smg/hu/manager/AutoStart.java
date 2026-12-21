package it.smg.hu.manager;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import it.smg.hu.R;
import it.smg.hu.projection.AudioProbe;
import it.smg.libs.aasdk.usb.LibUsbDevice;
import it.smg.hu.config.DriveTrace;
import it.smg.hu.config.Settings;
import it.smg.hu.service.ODAService;
import it.smg.hu.ui.PlayerActivity;
import it.smg.hu.ui.UserNotice;
import it.smg.libs.common.Log;

/**
 * Starts Android Auto by itself when the box is ready in accessory mode, as a
 * tap on Start would, once per arrival of the box: the car switched on (the
 * head unit booted or woke up) or the box plugged in again after being away
 * for at least AWAY_MS. A session started in an arrival, by hand or from
 * here, uses it up, so when the driver leaves the projection and the box
 * re-enumerates a few seconds later nothing starts again. The arrival in use
 * is kept in the settings, so closing the app, which ends its process,
 * changes nothing either.
 */
public final class AutoStart {

    private static final String TAG = "AutoStart";

    /** Away this long, the box is arriving again: re-enumerating takes a couple of seconds. */
    static final long AWAY_MS = 10_000L;
    /** The head unit slept this long since the session: the car was switched off. */
    static final long SLEPT_MS = 30_000L;
    /**
     * Boot times further apart than this: the head unit restarted. Generous,
     * because the clock can be corrected after boot.
     */
    static final long REBOOT_MS = 120_000L;
    /** Conservative fallback for firmware with no usable resume flags. */
    static final long BOOT_SETTLE_MS = 120_000L;

    /** Time to the legacy fallback, not a mandatory delay. */
    public static long settleLeftMs(long elapsed) {
        return Math.max(0L, BOOT_SETTLE_MS - Math.max(0L, elapsed));
    }

    /** The time now, three ways. */
    public static final class Now {
        final long wall;     // System.currentTimeMillis()
        final long elapsed;  // SystemClock.elapsedRealtime(): since boot, sleep included
        final long uptime;   // SystemClock.uptimeMillis(): since boot, sleep excluded

        public Now(long wall, long elapsed, long uptime) {
            this.wall = wall;
            this.elapsed = elapsed;
            this.uptime = uptime;
        }

        long bootAt() {
            return wall - elapsed;
        }

        long slept() {
            return elapsed - uptime;
        }

        public static Now system() {
            return new Now(System.currentTimeMillis(), SystemClock.elapsedRealtime(), SystemClock.uptimeMillis());
        }
    }

    /** Where the arrival in use is kept: the settings in the app, fields in the tests. */
    public interface Memory {
        /** {boot time, elapsed time, time asleep} when a session last started, or null. */
        long[] used();

        void used(long bootAt, long elapsed, long slept);
    }

    private static AutoStart app_;

    private final Memory memory_;
    private long awaySince_ = -1;

    AutoStart(Memory memory) {
        memory_ = memory;
    }

    /** The one the app uses, kept in Settings.Connectivity. */
    public static synchronized AutoStart app() {
        if (app_ == null) {
            final Settings.Connectivity settings = Settings.instance().connectivity;
            app_ = new AutoStart(new Memory() {
                @Override
                public long[] used() {
                    return settings.autoStartUsed();
                }

                @Override
                public void used(long bootAt, long elapsed, long slept) {
                    settings.autoStartUsed(bootAt, elapsed, slept);
                }
            });
        }
        return app_;
    }

    /** The box, or the accessory it turns into, went away. */
    public synchronized void onDetached(Now now) {
        if (awaySince_ < 0) {
            awaySince_ = now.elapsed;
        }
    }

    /** A session is starting, by hand or from here: this arrival is used. */
    public synchronized void onSessionStarted(Now now) {
        awaySince_ = -1;
        cancelRetry();
        memory_.used(now.bootAt(), now.elapsed, now.slept());
    }

    /**
     * The box is ready in accessory mode; wanted when the setting is on and
     * nothing is running. True when Android Auto should start by itself now:
     * the arrival is then used. Either way the box is back, so an absence
     * before this one no longer counts.
     */
    public synchronized boolean onReady(Now now, boolean wanted) {
        final boolean used = !eligible(now);
        awaySince_ = -1;
        if (used || !wanted) {
            return false;
        }
        cancelRetry();
        memory_.used(now.bootAt(), now.elapsed, now.slept());
        return true;
    }

    private boolean arrivalUsed(Now now) {
        final long[] used = memory_.used();
        if (used == null) {
            return false;
        }
        if (now.elapsed < used[1] || Math.abs(now.bootAt() - used[0]) > REBOOT_MS) {
            return false;   // the head unit restarted since
        }
        if (now.slept() - used[2] >= SLEPT_MS) {
            return false;   // it slept since: the car was switched off
        }
        return awaySince_ < 0 || now.elapsed - awaySince_ < AWAY_MS;
    }

    // One permit after a recoverable disconnect. It cannot turn a voluntary
    // exit into a second start, or survive a restart of the application.
    private long retryUntil_ = -1;

    synchronized void allowRetry(long now) {
        retryUntil_ = now + UsbReconnect.WINDOW_MS;
    }

    synchronized void cancelRetry() {
        retryUntil_ = -1;
    }

    synchronized boolean eligible(Now now) {
        return now.elapsed <= retryUntil_ || !arrivalUsed(now);
    }

    private static final ExecutorService reader_ = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "ODA-HondaReady");
        thread.setDaemon(true);
        return thread;
    });
    private static Pending pending_;
    private static final AtomicBoolean reading_ = new AtomicBoolean();

    /** Both the button and accessory broadcasts arrive on the main looper. */
    public static boolean waitForSettling() {
        if (!HondaPlatform.isAvailable()) return false;
        return schedule(true);
    }

    public static boolean startIfReady() {
        final Now now = Now.system();
        if (!Settings.instance().connectivity.autoStart() || !app().eligible(now)) {
            app().onReady(now, false);
            return false;
        }
        return schedule(false);
    }

    private static boolean schedule(boolean manual) {
        USBManager usb = USBManager.instance();
        final LibUsbDevice target = usb == null ? null : usb.aoapDevice();
        if (target == null || PlayerActivity.isActive()
                || !ConnectionManager.instance().isManualStartAllowed()) return false;
        if (pending_ != null && pending_.target == target) {
            pending_.manual |= manual;
            return true;
        }
        pending_ = new Pending(target, manual);
        pending_.run();
        return true;
    }

    static void recheck() {
        if (pending_ != null) pending_.run();
    }

    static void cancelPending() {
        if (pending_ != null) pending_.handler.removeCallbacks(pending_);
        pending_ = null;
        app().cancelRetry();
    }

    private static final class Pending implements Runnable {
        final LibUsbDevice target;
        final Handler handler = new Handler(Looper.getMainLooper());
        final long since = SystemClock.elapsedRealtime();
        boolean manual;
        boolean notified;
        StartupGate.State lastReported;

        Pending(LibUsbDevice target, boolean manual) {
            this.target = target;
            this.manual = manual;
        }

        boolean current() {
            if (pending_ != this) return false;
            if (USBManager.instance().aoapDevice() != target || PlayerActivity.isActive()
                    || !ConnectionManager.instance().isManualStartAllowed()
                    || (!manual && (!Settings.instance().connectivity.autoStart()
                    || !AutoStart.app().eligible(Now.system())))) {
                pending_ = null;
                return false;
            }
            return true;
        }

        @Override public void run() {
            if (!current()) return;
            handler.removeCallbacks(this);
            if (SystemClock.elapsedRealtime() - since >= BOOT_SETTLE_MS + 5000) {
                pending_ = null;
                if (manual) UserNotice.answer(R.string.autostart_unavailable);
                return;
            }
            if (!HondaPlatform.isAvailable()) {
                launch();
                return;
            }
            // Watchdog for a vendor binder that stops returning. Never queue
            // another binder call behind it or keep the activity alive.
            handler.postDelayed(this, 1000);
            if (!reading_.compareAndSet(false, true)) return;
            final long requestedAt = SystemClock.elapsedRealtime();
            reader_.execute(() -> {
                StartupGate.State state = StartupGate.State.UNKNOWN;
                try {
                    HondaConnectManager honda = HondaConnectManager.instance();
                    if (honda != null) state = honda.startupState();
                } catch (RuntimeException | LinkageError e) {
                    if (Log.isWarn()) Log.w(TAG, "Honda status unavailable", e);
                } finally {
                    final StartupGate.State snapshot = state;
                    handler.post(() -> {
                        reading_.set(false);
                        if (!current()) return;
                        // A binder reply from before standby is no longer evidence
                        // that the screen is available. Query the Honda again.
                        if (StartupGate.fresh(requestedAt, SystemClock.elapsedRealtime())) check(snapshot);
                        else run();
                    });
                }
            });
        }

        void check(StartupGate.State state) {
            handler.removeCallbacks(this);
            final long now = SystemClock.elapsedRealtime();
            final boolean canProbe = StartupGate.canProbe(state, now, Interruptions.mark().owed());
            if (state != lastReported) {
                lastReported = state;
                DriveTrace.event("startup Honda=" + state + " canProbe=" + canProbe);
            }
            if (canProbe && AudioProbe.readyForStart(USBManager.instance().applicationContext(),
                    AutoStart::recheck)) {
                launch();
                return;
            }
            if (manual && !notified && now - since > 750) {
                notified = true;
                UserNotice.answer(R.string.autostart_waiting);
            }
            // A successful audio probe triggers an immediate fresh Honda check.
            // Keep a slow fallback for an earlier probe, failure or a missing callback.
            handler.postDelayed(this, canProbe && now - since < 1500 ? 75 : 500);
        }

        void launch() {
            if (!current()) return;
            pending_ = null;
            final Now now = Now.system();
            if (!manual && !AutoStart.app().onReady(now, true)) return;
            DriveTrace.event("startup launch manual=" + manual + " waitMs=" + (now.elapsed - since));
            final Context app = USBManager.instance().applicationContext();
            final Intent player = new Intent(app, PlayerActivity.class);
            player.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            player.putExtra("mode", ODAService.MODE_USB);
            try {
                app.startActivity(player);
            } catch (RuntimeException e) {
                Log.e(TAG, "USB launch failed", e);
                UserNotice.answer(R.string.autostart_unavailable);
            }
        }
    }
}
