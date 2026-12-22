package it.smg.hu.ui;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import it.smg.hu.R;
import it.smg.hu.config.AppLocale;
import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.manager.ConnectionManager;
import it.smg.hu.manager.StartTimeline;
import it.smg.hu.projection.InputDevice;
import it.smg.hu.projection.AudioStats;
import it.smg.hu.projection.MicStats;
import it.smg.hu.projection.OMXVideoOutput;
import it.smg.hu.projection.VideoOutput;
import it.smg.hu.service.ODAService;
import it.smg.hu.ui.notification.AppBadge;
import it.smg.hu.ui.notification.NotificationFactory;
import it.smg.libs.common.Log;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class PlayerActivity extends Activity implements ServiceConnection, SurfaceHolder.Callback, InputDevice.OnKeyHolder {

    private final static String TAG = "PlayerActivity";
    private ODAService odaService_;

    private LocalBroadcastManager localBroadcastManager_;
    private BroadcastReceiver localReceiver_;

    private SurfaceView surfaceView_;
    private View.OnKeyListener keyListener_;

    // Statistics overlay (Settings > Video). Collapsed it is a small status
    // pill, a coloured dot each for latency, decoder, Honda source and
    // microphone; tapped, it opens a card with the sections and Save;
    // long-pressed, it moves to the next corner. State kept in the settings.
    // Refreshed every second (the native report changes every 2 s).
    private static final long STATS_REFRESH_MS = 1000;
    private static final String STATS_VIDEO = "video";
    private static final String STATS_HONDA = "honda";
    private static final String STATS_MIC = "mic";
    /** The guided tests (TestOverlay), in place of a section's text. */
    public static final String STATS_TEST = "test";
    private static final int[] STATS_GRAVITY = {
            Gravity.TOP | Gravity.LEFT, Gravity.TOP | Gravity.RIGHT,
            Gravity.BOTTOM | Gravity.RIGHT, Gravity.BOTTOM | Gravity.LEFT};
    private static final int STATS_GOOD = 0xFF4CAF50;
    private static final int STATS_WARN = 0xFFFFC107;
    private static final int STATS_BAD = 0xFFF44336;
    private static final int STATS_NONE = 0xFF9E9E9E;
    private LinearLayout statsPanel_;
    private TextView statsPill_;
    private View statsCard_;
    private TextView statsView_;
    private TextView statsTabVideo_;
    private TextView statsTabHonda_;
    private TextView statsTabMic_;
    private TextView statsTabTest_;
    private TextView statsSave_;
    /** Null if its views could not be bound: the statistics go on without the tests. */
    private TestOverlay testOverlay_;
    private String statsSection_ = STATS_VIDEO;
    private boolean statsExpanded_;
    private int statsCorner_;
    // The texts last shown, for Save.
    private String lastSummary_ = "";
    private String lastVideo_ = "";
    private String lastHonda_ = "";
    private String lastMic_ = "";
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
        surfaceView_.getHolder().addCallback(this);
    }

    private void initStatsPanel() {
        getLayoutInflater().inflate(R.layout.player_stats, (FrameLayout) findViewById(R.id.player_content), true);
        statsPanel_ = findViewById(R.id.statsPanel);
        statsPill_ = findViewById(R.id.statsPill);
        statsCard_ = findViewById(R.id.statsCard);
        statsView_ = findViewById(R.id.videoStats);
        statsTabVideo_ = findViewById(R.id.statsTabVideo);
        statsTabHonda_ = findViewById(R.id.statsTabHonda);
        statsTabMic_ = findViewById(R.id.statsTabMic);
        statsTabTest_ = findViewById(R.id.statsTabTest);
        statsSave_ = findViewById(R.id.statsSave);
        try {
            testOverlay_ = new TestOverlay(this);
        } catch (RuntimeException e) {
            Log.e(TAG, "guided tests not shown over the projection", e);
            testOverlay_ = null;
            statsTabTest_.setVisibility(View.GONE);
        }

        final Settings.Video video = Settings.instance().video;
        final String section = video.statsSection();
        statsSection_ = STATS_HONDA.equals(section) || STATS_MIC.equals(section)
                || (STATS_TEST.equals(section) && testOverlay_ != null) ? section : STATS_VIDEO;
        statsExpanded_ = video.statsExpanded();
        statsCorner_ = Math.max(0, Math.min(STATS_GRAVITY.length - 1, video.statsCorner()));

        statsPill_.setBackgroundDrawable(rounded(0xCC000000, 17));
        statsCard_.setBackgroundDrawable(rounded(0xD9000000, 12));
        statsPill_.setOnClickListener(v -> {
            statsExpanded_ = !statsExpanded_;
            Settings.instance().video.statsExpanded(statsExpanded_);
            renderStats();
        });
        statsPill_.setOnLongClickListener(v -> {
            statsCorner_ = (statsCorner_ + 1) % STATS_GRAVITY.length;
            Settings.instance().video.statsCorner(statsCorner_);
            placeStatsPanel();
            return true;
        });
        bindStatsTab(statsTabVideo_, STATS_VIDEO);
        bindStatsTab(statsTabHonda_, STATS_HONDA);
        bindStatsTab(statsTabMic_, STATS_MIC);
        bindStatsTab(statsTabTest_, STATS_TEST);
        statsSave_.setOnClickListener(v -> saveStats());
        placeStatsPanel();
        styleStatsTabs();
    }

    /** A rounded background; the radius in dp. */
    private GradientDrawable rounded(int color, float radiusDp) {
        final GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radiusDp * getResources().getDisplayMetrics().density);
        return shape;
    }

    // The panel in its corner; at the bottom the card opens upwards, above the pill.
    private void placeStatsPanel() {
        final FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) statsPanel_.getLayoutParams();
        params.gravity = STATS_GRAVITY[statsCorner_];
        statsPanel_.setLayoutParams(params);
        final boolean right = statsCorner_ == 1 || statsCorner_ == 2;
        final boolean bottom = statsCorner_ >= 2;
        statsPanel_.setGravity(right ? Gravity.RIGHT : Gravity.LEFT);
        statsPanel_.removeView(statsPill_);
        statsPanel_.addView(statsPill_, bottom ? 1 : 0);
        final LinearLayout.LayoutParams card = (LinearLayout.LayoutParams) statsCard_.getLayoutParams();
        final int gap = Math.round(4 * getResources().getDisplayMetrics().density);
        card.topMargin = bottom ? 0 : gap;
        card.bottomMargin = bottom ? gap : 0;
        statsCard_.setLayoutParams(card);
    }

    // A tab shows its section in the card. The tab takes the touch: it does
    // not reach the projection.
    private void bindStatsTab(TextView tab, final String section) {
        tab.setOnClickListener(v -> {
            statsSection_ = section;
            Settings.instance().video.statsSection(section);
            styleStatsTabs();
            renderStats();
        });
    }

    private void styleStatsTabs() {
        styleStatsTab(statsTabVideo_, STATS_VIDEO.equals(statsSection_));
        styleStatsTab(statsTabHonda_, STATS_HONDA.equals(statsSection_));
        styleStatsTab(statsTabMic_, STATS_MIC.equals(statsSection_));
        styleStatsTab(statsTabTest_, STATS_TEST.equals(statsSection_));
        statsSave_.setBackgroundDrawable(rounded(0x3326C6DA, 10));
        statsSave_.setTextColor(0xFF80DEEA);
    }

    private void styleStatsTab(TextView tab, boolean open) {
        tab.setBackgroundDrawable(rounded(open ? 0xFFFFFFFF : 0x33FFFFFF, 10));
        tab.setTextColor(open ? 0xFF000000 : 0xFFFFFFFF);
    }

    private void renderStats() {
        final String report = VideoOutput.activeStatsReport();
        final HondaConnectManager honda = hondaManager();
        final String steering = honda != null ? honda.steeringStatus() : null;
        final List<StatsSummary.Item> items = StatsSummary.items(report, steering,
                Settings.instance().video.decoderSoftware(), OMXVideoOutput.softwareFallbackActive(),
                MicStats.summary(), AudioStats.summary());
        statsPill_.setText(pillText(items, statsExpanded_));

        lastSummary_ = StatsSummary.plain(items);
        lastVideo_ = "preset " + OMXVideoOutput.activePreset() + " | " + TestReport.profileWord() + "\n"
                + (report != null ? report : getString(R.string.video_stats_waiting))
                + "\n" + StartTimeline.app().report();
        lastHonda_ = hondaSection(steering);
        lastMic_ = (honda != null ? "honda audio pwr " + honda.audioPowerStatus() + " | " + honda.volumeStatus() + "\n" : "")
                + AudioStats.report() + "\n" + MicStats.report()
                + (honda != null ? "\nhu-vr " + honda.micVrMode() : "");

        if (!statsExpanded_) {
            statsCard_.setVisibility(View.GONE);
            if (testOverlay_ != null) {
                testOverlay_.show(false);
            }
            return;
        }
        // The guided tests take the place of the text while their tab is open.
        final boolean tests = STATS_TEST.equals(statsSection_) && testOverlay_ != null;
        if (testOverlay_ != null) {
            testOverlay_.show(tests);
        }
        statsView_.setVisibility(tests ? View.GONE : View.VISIBLE);
        if (!tests) {
            statsView_.setText(STATS_HONDA.equals(statsSection_) ? lastHonda_
                    : STATS_MIC.equals(statsSection_) ? lastMic_ : lastVideo_);
        }
        statsCard_.setVisibility(View.VISIBLE);
    }

    // Collapsed: the dots and short words ("117 ms", "sw", "AA", "mic");
    // open: the full texts ("19 fps · 117 ms", …, "mic open -18 dB").
    private static CharSequence pillText(List<StatsSummary.Item> items, boolean full) {
        final SpannableStringBuilder text = new SpannableStringBuilder();
        for (StatsSummary.Item item : items) {
            if (text.length() > 0) {
                text.append("   ");
            }
            final int dot = text.length();
            text.append("\u25CF ");
            text.setSpan(new ForegroundColorSpan(statsColor(item.level)), dot, dot + 1,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.append(full ? item.full : item.compact);
        }
        return text;
    }

    private static int statsColor(StatsSummary.Level level) {
        switch (level) {
            case GOOD:
                return STATS_GOOD;
            case WARN:
                return STATS_WARN;
            case BAD:
                return STATS_BAD;
            default:
                return STATS_NONE;
        }
    }

    private String hondaSection(String steering) {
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
        return text.length() > 0 ? text.toString() : "hu -";
    }

    // Every section in one text file (StatsSnapshot), written off the main thread.
    private void saveStats() {
        renderStats();
        final String content = "JazzPlay " + versionName() + " - "
                + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + "\n"
                + lastSummary_ + "\n\n== Video ==\n" + lastVideo_
                + "\n\n== Honda ==\n" + lastHonda_
                + "\n\n== Audio ==\n" + lastMic_
                + "\n\n== Prove ==\n" + TestReport.section() + "\n";
        final Context app = getApplicationContext();
        new Thread(() -> {
            final File file = StatsSnapshot.save(app, content);
            statsHandler_.post(() -> Toast.makeText(app, file != null
                    ? app.getString(R.string.stats_saved, file.getAbsolutePath())
                    : app.getString(R.string.stats_save_failed), Toast.LENGTH_LONG).show());
        }, "ODA-stats-save").start();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return "?";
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
            if (statsPanel_ == null) initStatsPanel();
            statsPanel_.setVisibility(View.VISIBLE);
            statsHandler_.post(statsTick_);
        } else if (statsPanel_ != null) {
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
        if (testOverlay_ != null) {
            testOverlay_.release();
        }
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
