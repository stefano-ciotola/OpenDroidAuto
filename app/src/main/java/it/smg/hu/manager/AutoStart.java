package it.smg.hu.manager;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import it.smg.hu.R;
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
    /**
     * Android Auto does not start by itself before the head unit has been up
     * this long. The Honda's own services, the sound ones among them, are
     * still coming up when its home screen appears, about seventy seconds
     * after a cold start: on 18 December 2026 a session that began eight
     * seconds after the home screen found the sound server not answering,
     * and it never did again until the next restart. Whether the early
     * start had a part in it is not known; waiting costs a minute, on the
     * rare cold start only (the head unit normally sleeps and wakes). That
     * session had been started by hand, so a tap on Start waits as well
     * (waitForSettling): the driver is told how long, and Android Auto
     * starts when the time is up.
     */
    static final long BOOT_SETTLE_MS = 120_000L;

    /** How long an automatic start still has to wait, the head unit having been up for elapsed ms; 0 when it can go. */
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
        memory_.used(now.bootAt(), now.elapsed, now.slept());
    }

    /**
     * The box is ready in accessory mode; wanted when the setting is on and
     * nothing is running. True when Android Auto should start by itself now:
     * the arrival is then used. Either way the box is back, so an absence
     * before this one no longer counts.
     */
    public synchronized boolean onReady(Now now, boolean wanted) {
        final boolean used = arrivalUsed(now);
        awaySince_ = -1;
        if (used || !wanted) {
            return false;
        }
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

    private static boolean settling_;
    /** Start was tapped during the wait: when it is over Android Auto starts as that tap would have started it. */
    private static boolean askedByHand_;

    /**
     * A tap on Start. True when the head unit has only just started and the
     * start has to wait (BOOT_SETTLE_MS): the driver is told how long, and
     * Android Auto starts by itself when the time is up, if the box is
     * still there. False when the start can go now.
     */
    public static boolean waitForSettling(Context context) {
        final long settle = settleLeftMs(SystemClock.elapsedRealtime());
        if (settle <= 0) {
            return false;
        }
        synchronized (AutoStart.class) {
            askedByHand_ = true;
        }
        if (Log.isInfo()) Log.i(TAG, "Start tapped, but the head unit started " + SystemClock.elapsedRealtime() / 1000 + " s ago: Android Auto starts in " + (settle + 999) / 1000 + " s");
        UserNotice.answer(R.string.autostart_waiting, (int) ((settle + 999) / 1000));
        startWhenSettled(context, settle);
        return true;
    }

    /** Starts Android Auto once the head unit has settled; one such wait at a time. */
    private static void startWhenSettled(Context context, long settleMs) {
        synchronized (AutoStart.class) {
            if (settling_) {
                return;
            }
            settling_ = true;
        }
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            final boolean byHand;
            synchronized (AutoStart.class) {
                settling_ = false;
                byHand = askedByHand_;
                askedByHand_ = false;
            }
            try {
                final USBManager usb = USBManager.instance();
                if (usb == null || usb.aoapDevice() == null) {
                    if (Log.isInfo()) Log.i(TAG, "the head unit has settled, the box is gone: nothing to start");
                    return;
                }
                if (byHand) {
                    startAskedByHand(app);
                } else {
                    startIfReady(app);
                }
            } catch (RuntimeException e) {
                Log.e(TAG, "start after settling failed", e);
            }
        }, settleMs + 250);
    }

    /** The start a tap asked for while the head unit was settling: as that tap would have made it. */
    private static void startAskedByHand(Context app) {
        if (PlayerActivity.isActive() || !ConnectionManager.instance().isManualStartAllowed()) {
            if (Log.isInfo()) Log.i(TAG, "the head unit has settled: Android Auto is running already, or may not start now");
            return;
        }
        if (Log.isInfo()) Log.i(TAG, "the head unit has settled: starting Android Auto, as asked by hand");
        final Intent player = new Intent(app, PlayerActivity.class);
        player.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        player.putExtra("mode", ODAService.MODE_USB);
        app.startActivity(player);
    }

    /**
     * Called when the box is ready (USBManager.ATTACH_AOAP_DEVICE): opens the
     * projection when the setting is on, nothing is running and this arrival
     * of the box is still unused. True when it did.
     */
    public static boolean startIfReady(Context context) {
        final boolean wanted = Settings.instance().connectivity.autoStart() && !PlayerActivity.isActive()
                && ConnectionManager.instance().isManualStartAllowed();
        final Now now = Now.system();
        final long settle = settleLeftMs(now.elapsed);
        if (wanted && settle > 0) {
            // The head unit has only just started: not yet (BOOT_SETTLE_MS).
            // The arrival stays unused, and this is asked again when the
            // time is up, if the box is still there.
            if (Log.isInfo()) {
                Log.i(TAG, "box ready, but the head unit started " + now.elapsed / 1000 + " s ago: Android Auto starts by itself in "
                        + (settle + 999) / 1000 + " s");
            }
            // Said on screen too: a projection that does not open looks broken.
            UserNotice.show(R.string.autostart_waiting, (int) ((settle + 999) / 1000));
            startWhenSettled(context, settle);
            return false;
        }
        if (!app().onReady(now, wanted)) {
            if (wanted && Log.isInfo()) Log.i(TAG, "box ready, this arrival already had its session: not starting");
            return false;
        }
        if (Log.isInfo()) Log.i(TAG, "box ready: starting Android Auto");
        final Intent player = new Intent(context.getApplicationContext(), PlayerActivity.class);
        player.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        player.putExtra("mode", ODAService.MODE_USB);
        context.getApplicationContext().startActivity(player);
        return true;
    }
}
