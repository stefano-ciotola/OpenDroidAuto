package it.smg.hu.manager;

import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;

import it.smg.libs.common.Log;

/**
 * Says "mute off" to the Honda's interruption sound service: the call its own
 * AudioTrack makes when a voice track stops, which puts the music back on
 * the driver's speaker (InterruptionMark tells why it can go missing).
 *
 * The service ("InterruptSoundService", the native IntrSndSvc) is not in the
 * head unit's SDK jar, so the call is made by hand, as libISS.so makes it
 * (read from the system export of 5 December 2026): the interface token,
 * one int, transaction 2. The int is the "aside speaker" flag, 1 for the
 * streams this application plays voices on. The service only counts the
 * call and sends the amplifier its volume message with "mix" when the count
 * is back to zero; it calls nothing else, so it answers even when the sound
 * server does not.
 *
 * Sent once too often it does no harm: the count goes below zero, the next
 * voice still gets the driver's speaker to itself (a "mute on" always asks
 * for that) and the music still comes back after it.
 *
 * Only ever called on a thread that can be lost: a service that does not
 * answer would keep its caller for ever.
 */
public final class HondaInterruptSound {

    private static final String TAG = "HondaInterruptSound";
    private static final String SERVICE = "InterruptSoundService";
    /** IIntrSndSvc: 1 MuteOn(int), 2 MuteOff(int). */
    private static final int MUTE_OFF = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int ASIDE_SPEAKER = 1;

    /** What a call came to. */
    public static final int SENT = 0;
    /** Not a Honda, or its service is not there. */
    public static final int NO_SERVICE = 1;
    /** The service refused the call or it failed on the way. */
    public static final int FAILED = 2;

    private HondaInterruptSound() {
    }

    /** Sends one "mute off". Blocks while the service answers; never throws. */
    public static int muteOff() {
        if (!HondaPlatform.isAvailable()) {
            return NO_SERVICE;
        }
        final IBinder service;
        try {
            final Class<?> manager = Class.forName("android.os.ServiceManager");
            final Method getService = manager.getMethod("getService", String.class);
            service = (IBinder) getService.invoke(null, SERVICE);
        } catch (Throwable e) {
            Log.e(TAG, "service manager not reached", e);
            return NO_SERVICE;
        }
        if (service == null) {
            if (Log.isWarn()) Log.w(TAG, SERVICE + " not found");
            return NO_SERVICE;
        }
        final Parcel data = Parcel.obtain();
        final Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            data.writeInt(ASIDE_SPEAKER);
            final boolean taken = service.transact(MUTE_OFF, data, reply, 0);
            if (Log.isInfo()) Log.i(TAG, "mute off sent to " + SERVICE + (taken ? "" : " (not taken)"));
            return taken ? SENT : FAILED;
        } catch (Throwable e) {
            Log.e(TAG, "mute off not sent", e);
            return FAILED;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
