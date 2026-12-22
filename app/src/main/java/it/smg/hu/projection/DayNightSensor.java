package it.smg.hu.projection;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;

import androidx.annotation.NonNull;

import java.util.List;

import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.libs.common.Log;
import it.smg.libs.aasdk.projection.ISensor;

public class DayNightSensor implements ISensor, LocationListener {

    private static final String TAG = "DayNightSensor";

    private final Context context_;
    // Written by the location/timer thread, read by isNight() from a native
    // projection thread.
    private volatile int currentState_;
    private TwilightCalculator twilightCalculator_;
    private LocationManager locationManager_;
    private HandlerThread handlerThread_;
    private Handler handler_;
    private Runnable timeCallback_;
    private Listener listener_;

    public DayNightSensor(Context ctx){
        context_ = ctx;
        Settings settings = Settings.instance();

        switch (settings.video.nightMode()){
            case ISensor.NIGHT:
                currentState_ = IS_NIGHT;
                break;
            case ISensor.TIME_GPS:
                initTwilightCalculator();
                break;
            case ISensor.DAY:
                currentState_ = IS_DAY;
                break;
            default:
                if (Log.isWarn()) Log.w(TAG, "unknown night mode, use DAY");
                currentState_ = IS_DAY;
        }
    }


//    @Override
//    public void onSteeringWheelKey(int keyType) {
//        // Not used here
//    }

    private void initTwilightCalculator(){
        twilightCalculator_ = new TwilightCalculator();

        locationManager_ = (LocationManager) context_.getSystemService(Context.LOCATION_SERVICE);
        if (locationManager_ == null) {
            currentState_ = IS_DAY;
            return;
        }
        try {
            // Twilight changes slowly. Avoid processing every GPS fix.
            locationManager_.requestLocationUpdates(LocationManager.GPS_PROVIDER, 60_000L, 0, this);
        } catch (IllegalArgumentException | SecurityException unavailable) {
            // GPS is optional. The timer can still use a cached network fix.
            if (Log.isWarn()) Log.w(TAG, "GPS unavailable for automatic night mode");
        }

        Location l = getLastKnownLocation();
        if (l != null){
            if (Log.isDebug()) Log.d(TAG, "Found last knonw location " + l.getLatitude() + " - " + l.getLongitude());
            twilightCalculator_.calculateTwilight(System.currentTimeMillis(), l.getLatitude(), l.getLongitude());
            currentState_ = twilightCalculator_.mState;
        } else {
            if (Log.isDebug()) Log.d(TAG, "last location not known, init to day");
            currentState_ = IS_DAY;
        }

        handlerThread_ = new HandlerThread("DayNightSensor-thread");
        handlerThread_.start();
        handler_ = new Handler(handlerThread_.getLooper());
        timeCallback_ = new Runnable() {
            @Override
            public void run() {
                Location l = getLastKnownLocation();
                if (Log.isVerbose()) Log.v(TAG, "location " + l);
                if (l != null){
                    onLocationChanged(l);
                }
                startTimeCheck();
            }
        };

        startTimeCheck();
    }

    private Location getLastKnownLocation() {
        final List<String> providers;
        try {
            providers = locationManager_.getProviders(true);
        } catch (SecurityException unavailable) {
            return null;
        }
        Location bestLocation = null;
        for (String provider : providers) {
            Location l;
            try {
                l = locationManager_.getLastKnownLocation(provider);
            } catch (SecurityException | IllegalArgumentException unavailable) {
                continue;
            }
            if (l == null) {
                continue;
            }
            if (bestLocation == null || l.getAccuracy() < bestLocation.getAccuracy()) {
                // Found best last known location: %s", l);
                bestLocation = l;
            }
        }
        return bestLocation;
    }

    private void startTimeCheck() {
        // Read once: this reschedules itself from the sensor thread while stop()
        // can null the field from the teardown thread, which used to throw an NPE
        // on a thread with no handler - killing the process mid-teardown.
        Handler handler = handler_;
        if (handler != null) {
            handler.postDelayed(timeCallback_, 60*1000); // 10*60*1000
        }
    }

    @Override
    public void onLocationChanged(@NonNull Location location) {
        if (Log.isVerbose()) Log.v(TAG, "time: " + System.currentTimeMillis() + ", lat: " + location.getLatitude() + ", log: " + location.getLongitude());
        twilightCalculator_.calculateTwilight(System.currentTimeMillis(), location.getLatitude(), location.getLongitude());

        if (currentState_ != twilightCalculator_.mState){
            if (Log.isInfo()) Log.i(TAG, "state changed, new state " + twilightCalculator_.mState);
            currentState_ = twilightCalculator_.mState;
            if (listener_ != null) {
                listener_.onDayNightUpdate(isNight());
            }
        }
    }

    @Override
    public void onStatusChanged(String s, int i, Bundle bundle) {

    }

    @Override
    public void onProviderEnabled(String s) {

    }

    @Override
    public void onProviderDisabled(String s) {

    }

    @Override
    public void stop() {
        if (Log.isInfo()) Log.i(TAG, "stop");
        if (Settings.instance().advanced.hondaIntegrationEnabled()) {
            HondaConnectManager.instance().setDayNightListener(null);
        }

        if (locationManager_ != null) removeLocationUpdates();
        Handler handler = handler_;
        HandlerThread handlerThread = handlerThread_;
        handler_ = null;
        handlerThread_ = null;
        if (handler != null){
            if (Log.isDebug()) Log.d(TAG, "remove handler callbacks");
            handler.removeCallbacks(timeCallback_);
        }
        if (handlerThread != null){
            // quit(), not interrupt(): a thread parked in MessageQueue.next() does
            // not react to interruption, so the old code leaked one HandlerThread
            // per session - which this hardware cannot afford.
            handlerThread.quit();
        }
        if (Log.isDebug()) Log.d(TAG, "done");
    }

    // Lint 8.7 reads the API range prefix "1..22;" as part of the permission.
    // Both location permissions are declared and checked in the packaged APK.
    @android.annotation.SuppressLint("MissingPermission")
    private void removeLocationUpdates() {
        try {
            locationManager_.removeUpdates(this);
        } catch (SecurityException revoked) {
            // Still release the timer thread if access changed mid-session.
            if (Log.isWarn()) Log.w(TAG, "Location permission revoked during projection");
        }
    }

    @Override
    public boolean isNight() {
        return currentState_ == IS_NIGHT;
    }

    @Override
    public void setListener(Listener listener) {
        listener_ = listener;
    }
}
