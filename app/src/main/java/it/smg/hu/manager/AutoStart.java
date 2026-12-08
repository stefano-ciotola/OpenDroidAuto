package it.smg.hu.manager;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import it.smg.hu.config.Settings;
import it.smg.hu.service.ODAService;
import it.smg.hu.ui.PlayerActivity;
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

    /**
     * Called when the box is ready (USBManager.ATTACH_AOAP_DEVICE): opens the
     * projection when the setting is on, nothing is running and this arrival
     * of the box is still unused. True when it did.
     */
    public static boolean startIfReady(Context context) {
        final boolean wanted = Settings.instance().connectivity.autoStart() && !PlayerActivity.isActive()
                && ConnectionManager.instance().isManualStartAllowed();
        if (!app().onReady(Now.system(), wanted)) {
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
