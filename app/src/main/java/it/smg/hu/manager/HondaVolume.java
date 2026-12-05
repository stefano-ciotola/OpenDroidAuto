package it.smg.hu.manager;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;

import it.smg.libs.common.Log;

/**
 * The Honda's volumes and mute, read from its volume service for the
 * statistics' Audio tab: "no sound" can also be a volume at 0 or a mute, and
 * Siri, calls and the Bluetooth source each have their own volume.
 *
 * The service's interface is not in the head unit SDK jar, so the call is
 * made by hand, as its own clients do (EcNcService, from the system export of
 * 5 December): bind with the action
 * "com.fujitsu_ten.displayaudio.volumeservice.IVolumeService", then
 * getVolStatus() is transaction 6; the reply is the exception header, a
 * non-null flag and fourteen ints (NoticeVolStatus): volume, mute, car speed
 * link, service gain +/- and value, then the HDMI, call ring, call, Bluetooth
 * audio, RDS, other and Siri volumes, the audio mode and an update mask.
 * Read only, every 2 s on its own thread while the statistics look at it.
 */
final class HondaVolume implements ServiceConnection {

    private static final String TAG = "HondaVolume";
    private static final String DESCRIPTOR = "com.fujitsu_ten.displayaudio.volumeservice.IVolumeService";
    private static final int GET_VOL_STATUS = IBinder.FIRST_CALL_TRANSACTION + 5;
    private static final long POLL_MS = 2000;

    private final Context context_;
    private HandlerThread thread_;
    private volatile Handler handler_;
    private volatile IBinder binder_;
    private volatile String status_ = "vol ?";
    private boolean bound_;

    HondaVolume(Context context) {
        context_ = context.getApplicationContext() != null ? context.getApplicationContext() : context;
    }

    /** Binds and starts reading; does nothing when already started. */
    synchronized void start() {
        if (thread_ != null) {
            return;
        }
        thread_ = new HandlerThread("ODA-honda-volume");
        thread_.start();
        handler_ = new Handler(thread_.getLooper());
        try {
            bound_ = context_.bindService(new Intent(DESCRIPTOR), this, Context.BIND_AUTO_CREATE);
            if (!bound_) {
                status_ = "vol (no service)";
            }
        } catch (RuntimeException e) {
            bound_ = false;
            status_ = "vol (" + e.getClass().getSimpleName() + ")";
            if (Log.isWarn()) Log.w(TAG, "volume service not bound", e);
        }
        handler_.post(poll_);
    }

    synchronized void stop() {
        if (thread_ == null) {
            return;
        }
        final Handler handler = handler_;
        handler_ = null;
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
        thread_.quit();
        thread_ = null;
        if (bound_) {
            try {
                context_.unbindService(this);
            } catch (RuntimeException ignored) {
            }
            bound_ = false;
        }
        binder_ = null;
        status_ = "vol ?";
    }

    /** "vol 12 mute 0 mode 197 | siri 10 call 12 bt 8 other 9", or why not. */
    String status() {
        return status_;
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        binder_ = service;
        final Handler handler = handler_;
        if (handler != null) {
            handler.post(this::read);
        }
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        binder_ = null;
        status_ = "vol (disconnected)";
    }

    private final Runnable poll_ = new Runnable() {
        @Override
        public void run() {
            read();
            final Handler handler = handler_;
            if (handler != null) {
                handler.postDelayed(this, POLL_MS);
            }
        }
    };

    private void read() {
        final IBinder binder = binder_;
        if (binder == null) {
            return;
        }
        final Parcel data = Parcel.obtain();
        final Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            binder.transact(GET_VOL_STATUS, data, reply, 0);
            reply.readException();
            if (reply.readInt() == 0) {
                status_ = "vol -";
                return;
            }
            final int[] values = new int[14];
            for (int i = 0; i < values.length; i++) {
                values[i] = reply.readInt();
            }
            status_ = format(values);
        } catch (Exception e) {
            status_ = "vol (" + e.getClass().getSimpleName() + ")";
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** The fourteen ints of NoticeVolStatus, in parcel order, as the overlay shows them. */
    static String format(int[] v) {
        return "vol " + v[0] + " mute " + v[1] + " mode " + v[12]
                + " | siri " + v[11] + " call " + v[7] + " ring " + v[6] + " bt " + v[8] + " other " + v[10];
    }
}
