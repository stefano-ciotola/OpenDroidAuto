package it.smg.hu.ui;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import it.smg.hu.R;
import it.smg.hu.config.AppLocale;
import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.manager.ConnectionManager;
import it.smg.hu.projection.InputDevice;
import it.smg.hu.projection.MicStats;
import it.smg.hu.projection.OMXVideoOutput;
import it.smg.hu.projection.VideoOutput;
import it.smg.hu.service.ODAService;
import it.smg.hu.ui.notification.AppBadge;
import it.smg.hu.ui.notification.NotificationFactory;
import it.smg.libs.common.Log;

public class PlayerActivity extends Activity implements ServiceConnection, SurfaceHolder.Callback, InputDevice.OnKeyHolder {

    private final static String TAG = "PlayerActivity";
    private ODAService odaService_;

    private LocalBroadcastManager localBroadcastManager_;
    private BroadcastReceiver localReceiver_;

    private SurfaceView surfaceView_;
    private View.OnKeyListener keyListener_;

    // Statistics overlay (Settings > Video): a tab per section, one open at a
    // time and remembered in the settings, and a one-line summary. With all
    // sections closed it is one thin row, so CarPlay stays usable underneath.
    // Refreshed every second (the native report changes every 2 s).
    private static final long STATS_REFRESH_MS = 1000;
    private static final String STATS_NONE = "none";
    private static final String STATS_VIDEO = "video";
    private static final String STATS_HONDA = "honda";
    private static final String STATS_MIC = "mic";
    private View statsPanel_;
    private TextView statsView_;
    private TextView statsSummary_;
    private TextView statsTabVideo_;
    private TextView statsTabHonda_;
    private TextView statsTabMic_;
    private String statsSection_ = STATS_NONE;
    private final Handler statsHandler_ = new Handler(Looper.getMainLooper());
    private final Runnable statsTick_ = new Runnable() {
        @Override
        public void run() {
            renderStats();
            statsHandler_.postDelayed(this, STATS_REFRESH_MS);
        }
    };

    // The Honda clock was hidden by onResume and must be restored in onPause.
    private HondaConnectManager clockHiddenBy_;

    private String startMode_;
    private boolean isRunning_ = false;
    private boolean isServiceBound_ = false;
    private boolean pendingGainFocus_ = false;
    private boolean pendingStart_ = false;

    private static boolean isActive_;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Log.isDebug()) Log.d(TAG, "onCreate");

        localBroadcastManager_ = LocalBroadcastManager.getInstance(this);

        if (savedInstanceState != null){
            startMode_ = savedInstanceState.getString("startMode");
            isRunning_ = savedInstanceState.getBoolean("isRunning");
        } else {
            Bundle b = getIntent().getExtras();
            startMode_ = b == null ? null : b.getString("mode");
        }
        if (startMode_ == null) {
            startMode_ = ConnectionManager.instance().mode();
        }

        if (Log.isDebug()) Log.d(TAG, "start mode: " + startMode_);

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);

        AppLocale.apply(this);
        setContentView(R.layout.activity_player);

        HondaConnectManager hondaManager = hondaManager();
        if (hondaManager != null){
            hondaManager.initialize();
        }

        surfaceView_ = findViewById(R.id.surfaceView);
        // Before the surface exists, or it would be created again.
        if (Settings.instance().video.surfaceRgbx()) {
            surfaceView_.getHolder().setFormat(android.graphics.PixelFormat.RGBX_8888);
        }
        initStatsPanel();
        surfaceView_.getHolder().addCallback(this);
    }

    private void initStatsPanel() {
        statsPanel_ = findViewById(R.id.statsPanel);
        statsView_ = findViewById(R.id.videoStats);
        statsSummary_ = findViewById(R.id.statsSummary);
        statsTabVideo_ = findViewById(R.id.statsTabVideo);
        statsTabHonda_ = findViewById(R.id.statsTabHonda);
        statsTabMic_ = findViewById(R.id.statsTabMic);
        final String saved = Settings.instance().video.statsSection();
        statsSection_ = STATS_VIDEO.equals(saved) || STATS_HONDA.equals(saved) || STATS_MIC.equals(saved)
                ? saved : STATS_NONE;
        bindStatsTab(statsTabVideo_, STATS_VIDEO);
        bindStatsTab(statsTabHonda_, STATS_HONDA);
        bindStatsTab(statsTabMic_, STATS_MIC);
        styleStatsTabs();
    }

    // A tab opens its section and closes the others; tapped again, it closes
    // its own. The tab takes the touch: it does not reach the projection.
    private void bindStatsTab(TextView tab, final String section) {
        tab.setOnClickListener(v -> {
            statsSection_ = section.equals(statsSection_) ? STATS_NONE : section;
            Settings.instance().video.statsSection(statsSection_);
            styleStatsTabs();
            renderStats();
        });
    }

    private void styleStatsTabs() {
        styleStatsTab(statsTabVideo_, STATS_VIDEO.equals(statsSection_));
        styleStatsTab(statsTabHonda_, STATS_HONDA.equals(statsSection_));
        styleStatsTab(statsTabMic_, STATS_MIC.equals(statsSection_));
    }

    private static void styleStatsTab(TextView tab, boolean open) {
        tab.setBackgroundColor(open ? 0xE6FFFFFF : 0xA0000000);
        tab.setTextColor(open ? 0xFF000000 : 0xFFFFFFFF);
    }

    private void renderStats() {
        final String report = VideoOutput.activeStatsReport();
        final HondaConnectManager honda = hondaManager();
        final String steering = honda != null ? honda.steeringStatus() : null;
        statsSummary_.setText(StatsSummary.build(report, steering, Settings.instance().video.decoderSoftware(),
                OMXVideoOutput.softwareFallbackActive(), MicStats.summary()));

        final String section;
        switch (statsSection_) {
            case STATS_VIDEO:
                section = report != null ? report : getString(R.string.video_stats_waiting);
                break;
            case STATS_HONDA: {
                final StringBuilder text = new StringBuilder();
                final HondaConnectManager clock = clockHiddenBy_;
                final String clockStatus = clock != null ? clock.fullScreenClockStatus() : null;
                if (clockStatus != null) {
                    text.append("hu-clock ").append(clockStatus);
                }
                if (steering != null) {
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append(steering);
                }
                section = text.length() > 0 ? text.toString() : "hu -";
                break;
            }
            case STATS_MIC:
                section = MicStats.report() + (honda != null ? "\nhu-vr " + honda.micVrMode() : "");
                break;
            default:
                section = null;
                break;
        }
        if (section == null) {
            statsView_.setVisibility(View.GONE);
        } else {
            statsView_.setText(section);
            statsView_.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Bundle b = intent != null ? intent.getExtras() : null;
        String requestedMode = b != null ? b.getString("mode") : null;
        if (requestedMode != null) {
            startMode_ = requestedMode;
            isRunning_ = false;
            pendingGainFocus_ = false;
            pendingStart_ = false;
            HondaConnectManager hondaManager = hondaManager();
            if (hondaManager != null) {
                hondaManager.initialize();
            }
            if (Log.isDebug()) Log.d(TAG, "onNewIntent starting mode: " + startMode_);
        } else if (startMode_ == null) {
            startMode_ = ConnectionManager.instance().mode();
            if (Log.isDebug()) Log.d(TAG, "onNewIntent resolved startMode_: " + startMode_);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        if (Log.isDebug()) Log.d(TAG, "onSaveInstanceState");
        super.onSaveInstanceState(outState);
        outState.putSerializable("startMode", startMode_);
        outState.putBoolean("isRunning", isRunning_);
    }

    @Override
    public void onBackPressed() {
        if (Log.isDebug()) Log.d(TAG, "onBackPressed");
        exitSession();
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (Log.isInfo()) Log.i(TAG, "Back button long pressed");

            exitSession();
            return true;
        }
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Log.isDebug()) Log.d(TAG, "onResume");

        Intent odaServiceIntent = new Intent(this, ODAService.class);
        startService(odaServiceIntent);
        // Track the binding from the moment it is accepted, not from
        // onServiceConnected: an onPause arriving before the connection lands
        // would otherwise skip unbindService and leak this ServiceConnection,
        // and the next onResume would bind the same object a second time.
        if (bindService(odaServiceIntent, this, BIND_AUTO_CREATE | BIND_ABOVE_CLIENT | BIND_IMPORTANT)) {
            isServiceBound_ = true;
        }

        HondaConnectManager hondaManager = hondaManager();
        if (hondaManager != null){
            hondaManager.initAudioBinding();
            hondaManager.onPlayerVisible(true);
            if (Settings.instance().car.hideHeadUnitClock()) {
                hondaManager.hideFullScreenClock();
                clockHiddenBy_ = hondaManager;
            }
        }

        if (NotificationFactory.instance() != null) {
            NotificationFactory.instance().dismissAll();
        }
        if (AppBadge.instance() != null) {
            AppBadge.instance().dismiss();
        }

        initReceivers();
        isActive_ = true;

        statsHandler_.removeCallbacks(statsTick_);
        if (Settings.instance().video.statsOverlay()) {
            statsPanel_.setVisibility(View.VISIBLE);
            statsHandler_.post(statsTick_);
        } else {
            statsPanel_.setVisibility(View.GONE);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // The status bar service shows its clock again when a full-screen
        // window gains focus, which happens after onResume.
        if (hasFocus && clockHiddenBy_ != null) {
            clockHiddenBy_.reapplyFullScreenClockHidden();
        }
    }

    @Override
    protected void onPause() {
        if (Log.isDebug()) Log.d(TAG, "onPause");
        super.onPause();
        statsHandler_.removeCallbacks(statsTick_);
        if (clockHiddenBy_ != null) {
            clockHiddenBy_.restoreFullScreenClock();
            clockHiddenBy_ = null;
        }
        pendingGainFocus_ = false;
        pendingStart_ = false;
        if (odaService_ != null) {
            odaService_.releaseFocus();
        }

        if (isServiceBound_) {
            isServiceBound_ = false;
            try {
                unbindService(this);
            } catch (IllegalArgumentException e) {
                Log.e(TAG, "service was not bound", e);
            }
        }

        HondaConnectManager hondaManager = hondaManager();
        if (hondaManager != null){
            hondaManager.sendToBackground();
            hondaManager.onPlayerVisible(false);
        }

        // The projection exit must always return to the dashboard cleanly.  A
        // floating badge here can reopen a half-torn-down PlayerActivity and
        // create a second Android Auto session.
        if (!isFinishing() && isRunning_ && AppBadge.instance() != null) {
            AppBadge.instance().show();
        }

        if (localReceiver_ != null) {
            localBroadcastManager_.unregisterReceiver(localReceiver_);
            localReceiver_ = null;
        }
        isActive_ = false;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (Log.isDebug()) Log.d(TAG, "onKeyDown: " + keyCode);

        if (event.getKeyCode() != KeyEvent.KEYCODE_BACK && keyListener_ != null){
            return keyListener_.onKey(surfaceView_, keyCode, event);
        }

        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (Log.isDebug()) Log.d(TAG, "onKeyUp: " + keyCode);

        if (event.getKeyCode() != KeyEvent.KEYCODE_BACK && keyListener_ != null){
            return keyListener_.onKey(surfaceView_, keyCode, event);
        }

        return super.onKeyUp(keyCode, event);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (Log.isDebug()) Log.d(TAG, "onStop");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (Log.isDebug()) Log.d(TAG, "onDestroy");
    }

    private void initReceivers(){
        if (Log.isDebug()) Log.d(TAG, "Registering LocalReceiver");
        IntentFilter localFilter = new IntentFilter();
        localFilter.addAction(ODAService.STOP_ACTION);
        localFilter.addAction(ODAService.STOP_VIDEO_INDICATION);
        localReceiver_ = new LocalReceiver();
        localBroadcastManager_.registerReceiver(localReceiver_, localFilter);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (Log.isDebug()) Log.d(TAG, "surfaceCreated");
        if (odaService_ == null) {
            return;
        }
        if (pendingGainFocus_ && isRunning_) {
            pendingGainFocus_ = false;
            odaService_.gainFocus();
        } else if (pendingStart_ && !isRunning_) {
            pendingStart_ = false;
            start();
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (Log.isDebug()) Log.d(TAG, "surfaceDestroyed");
        pendingGainFocus_ = false;
        pendingStart_ = false;
        if (odaService_ != null) {
            odaService_.releaseFocus();
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        if (Log.isDebug()) Log.d(TAG, "onServiceConnected ODAService");
        ODAService.ServiceBinder binder = (ODAService.ServiceBinder) service;
        odaService_ = binder.getService();

        isServiceBound_ = true;

        if (isRunning_) {
            if (!odaService_.isSessionActive()) {
                // Session ended or failed while PlayerActivity was paused and its receiver
                // was unregistered: return cleanly to MainActivity instead of showing a black screen.
                if (Log.isWarn()) Log.w(TAG, "session ended while paused; finishing PlayerActivity");
                isRunning_ = false;
                pendingGainFocus_ = false;
                pendingStart_ = false;
                finish();
                return;
            }
            if (startMode_ == null) {
                startMode_ = odaService_.currentMode();
            }
            gainFocusWhenSurfaceReady();
        } else if (odaService_.isSessionActive()) {
            isRunning_ = true;
            if (startMode_ == null) {
                startMode_ = odaService_.currentMode();
            }
            gainFocusWhenSurfaceReady();
        } else {
            startWhenSurfaceReady();
        }
    }

    private void gainFocusWhenSurfaceReady() {
        if (isSurfaceValid()) {
            pendingGainFocus_ = false;
            odaService_.gainFocus();
        } else {
            pendingGainFocus_ = true;
        }
    }

    private void startWhenSurfaceReady() {
        if (isSurfaceValid()) {
            pendingStart_ = false;
            start();
        } else {
            pendingStart_ = true;
        }
    }

    private boolean isSurfaceValid() {
        if (odaService_ == null || surfaceView_ == null || surfaceView_.getHolder() == null) {
            return false;
        }
        android.view.Surface surface = surfaceView_.getHolder().getSurface();
        return surface != null && surface.isValid();
    }

    /**
     * The Honda glue, or null when it is switched off or was never initialised.
     * HondaConnectManager.init() only runs at boot when the setting was already
     * enabled, so turning it on later leaves instance() null.
     */
    private HondaConnectManager hondaManager(){
        if (!Settings.instance().advanced.hondaIntegrationEnabled()){
            return null;
        }
        return HondaConnectManager.instance();
    }

    private void start(){

        HondaConnectManager hondaManager = hondaManager();
        if (hondaManager != null){
            hondaManager.adjustPermission();
        }

        if (startMode_ == null) {
            ConnectionManager.instance().failed(getString(R.string.connection_mode_missing));
            finish();
            return;
        }

        switch (startMode_){
            case ODAService.MODE_USB:
                odaService_.startUsb(surfaceView_, this);
                break;
            case ODAService.MODE_WIFI:
                odaService_.startWifi(surfaceView_, this);
                break;
            default:
                if (Log.isWarn()) Log.w(TAG, "unknown startMode: " + startMode_);
                return;
        }

        isRunning_ = true;
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        if (Log.isDebug()) Log.d(TAG, "onServiceDisconnected");
        odaService_ = null;
        // isServiceBound_ stays true on purpose: the service process died but the
        // binding is still registered, so onPause must still unbind it. Clearing
        // the flag here leaked the ServiceConnection on every service crash.
    }

    @Override
    public void setOnKeyListener(View.OnKeyListener listener) {
        keyListener_ = listener;
    }

    private class LocalReceiver extends BroadcastReceiver {
        private final static String TAG = "LocalReceiver";

        @Override
        public void onReceive(Context context, Intent intent) {
            if (Log.isDebug()) Log.d(TAG, "received action " + intent.getAction());
            if (ODAService.STOP_ACTION.equalsIgnoreCase(intent.getAction())){
                finish();

            } else if (ODAService.STOP_VIDEO_INDICATION.equalsIgnoreCase(intent.getAction())){
                moveTaskToBack(true);
            }
        }
    }

    public static boolean isActive(){
        return isActive_;
    }

    private void exitSession() {
        if (AppBadge.instance() != null) {
            AppBadge.instance().dismiss();
        }

        HondaConnectManager hondaConnectManager = hondaManager();
        if (hondaConnectManager != null){
            hondaConnectManager.endAudioBinding();
        }

        if (odaService_ != null) {
            ConnectionManager.instance().disconnecting(getString(R.string.connection_user_stopping));
            odaService_.shutdown();
            finish();
        } else {
            ConnectionManager.instance().userExited(getString(R.string.connection_user_stopped));
            finish();
        }
    }
}
