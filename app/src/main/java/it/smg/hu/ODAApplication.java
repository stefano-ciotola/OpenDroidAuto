package it.smg.hu;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;

import androidx.multidex.MultiDexApplication;

import it.smg.hu.config.AppLocale;
import it.smg.hu.config.ODALog;
import it.smg.hu.config.Settings;
import it.smg.hu.config.TestProfiles;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.manager.HondaPlatform;
import it.smg.hu.manager.ConnectionManager;
import it.smg.hu.manager.USBManager;
import it.smg.hu.manager.WIFIManager;
import it.smg.hu.service.ODAService;

import it.smg.hu.ui.notification.AppBadge;
import it.smg.hu.ui.notification.NotificationFactory;
import it.smg.libs.aasdk.Runtime;
import it.smg.libs.common.Log;

public class ODAApplication extends MultiDexApplication {

    private static final String TAG = "ODAApplication";

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // The system has just written its own locale back into the resources.
        AppLocale.apply(this);
    }

    @Override
    public void onTerminate() {
        super.onTerminate();
        Log.shutdown();
//        Runtime.delete();
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);

        Settings.build(base);
        // The profile this build starts from (TestProfiles), once: the app
        // installs over the old one and keeps its preferences. Before the
        // log is set up, which reads some of them.
        try {
            if (TestProfiles.applyOnce(Settings.instance().testStore(), TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION)) {
                android.util.Log.i(TAG, "settings profile " + TestProfiles.BUILD_PROFILE + " applied (first start of this build)");
                if (!TestProfiles.NORMAL.equals(TestProfiles.BUILD_PROFILE)) {
                    // A build made for testing: the settings open on Prove the first time.
                    Settings.instance().advanced.set(it.smg.hu.ui.SettingsActivity.LAST_SECTION,
                            it.smg.hu.ui.SettingsActivity.SECTION_TESTS);
                    Settings.instance().advanced.set(it.smg.hu.ui.SettingsActivity.LAST_SCROLL, 0);
                    // And the statistics over the projection open on the guided tests.
                    Settings.instance().video.statsSection(it.smg.hu.ui.PlayerActivity.STATS_TEST);
                    Settings.instance().video.statsExpanded(true);
                }
            }
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "settings profile not applied", e);
        }
        AppLocale.apply(base);

        final Thread.UncaughtExceptionHandler previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Runtime.setExceptionHandler((thread, t) -> {
            // android.util.Log is used directly (not the ODA file-log pipe) so this
            // line always reaches logcat, even if ODALog/Settings aren't in a state
            // where the custom logger can write.
            android.util.Log.e(TAG, "uncaughtException in " + thread.getName(), t);

            // First of all: a voice still playing when the process dies
            // leaves the Honda's driver speaker without music (LiveTracks).
            try {
                it.smg.hu.projection.LiveTracks.pauseAllBeforeLeaving();
            } catch (Throwable inner) {
                android.util.Log.e(TAG, "tracks not paused", inner);
            }

            try {
                Log.e(TAG, "uncaughtException in " + thread.getName(), t);
                Log.shutdown();

                Intent service = new Intent(this, ODAService.class);
                stopService(service);
            } catch (Throwable inner) {
                android.util.Log.e(TAG, "error while handling uncaughtException", inner);
            }

            // Hand off to Android's default handler so the crash still gets a
            // tombstone/"App has stopped" dialog and a FATAL EXCEPTION logcat entry,
            // instead of the process just disappearing with no trace.
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, t);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        });

        Runtime.init(getApplicationContext());
        Runtime.initLog(new ODALog());
    }

    public void onCreate() {
        super.onCreate();
        AppLocale.apply(this);

//        if (Log.isDebug()) Log.d(TAG, "Initialized jni: " + Runtime.handle());

        HondaPlatform.init(getApplicationContext());
        if (Settings.instance().advanced.hondaIntegrationEnabled()) {
            TestProfiles.configureHondaMicOnce(Settings.instance().testStore());
        }
        ConnectionManager.init(getApplicationContext());
        USBManager.init(getApplicationContext());
        WIFIManager.init(getApplicationContext());
        NotificationFactory.init(getApplicationContext());
        AppBadge.init(getApplicationContext());
        it.smg.hu.ui.UserNotice.init(getApplicationContext());
        // A run that ended with a voice still playing left the Honda's
        // driver speaker without music: put right before anything plays.
        it.smg.hu.manager.Interruptions.atStart();
        // Whether the head unit's sound server answers, asked once before
        // any session: a while from now, later still if the head unit has
        // only just started.
        it.smg.hu.projection.AudioProbe.atAppStart(getApplicationContext(),
                it.smg.hu.manager.AutoStart.settleLeftMs(android.os.SystemClock.elapsedRealtime()));
        if (Settings.instance().advanced.hondaIntegrationEnabled()) {
            HondaConnectManager.init(getApplicationContext());
        }
    }
}
