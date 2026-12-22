package it.smg.hu.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import it.smg.hu.BuildConfig;
import it.smg.hu.R;
import it.smg.hu.config.AppLocale;
import it.smg.hu.config.Settings;
import it.smg.hu.projection.InputDevice;
import it.smg.hu.ui.settings.AudioFragment;
import it.smg.hu.ui.settings.CarFragment;
import it.smg.hu.ui.settings.ConnectivityFragment;
import it.smg.hu.ui.settings.HondaFragment;
import it.smg.hu.ui.settings.KeymapFragment;
import it.smg.hu.ui.settings.TestFragment;
import it.smg.hu.ui.settings.VideoFragment;
import it.smg.libs.common.Log;

/**
 * Settings with a labelled rail on the left, so the current section is always
 * named. Switching section is instant on purpose: it happens tens of times in
 * a row, and any transition would only make it feel slower.
 *
 * The final section and the diagnostic layouts are for debug builds only.
 * Keep the six production positions stable across upgrades.
 */
public class SettingsActivity extends FragmentActivity implements InputDevice.OnKeyHolder {
    private static final String TAG = "SettingsActivity";
    private static final String SELECTED_NAVIGATION_ID = "selectedNavigationId";
    private static final int[] NAVIGATION_IDS = {
            R.id.car_settings, R.id.video_settings, R.id.audio_settings, R.id.conn_settings,
            R.id.keymap_settings, R.id.honda_settings, R.id.test_settings
    };
    private static final int[] NAVIGATION_ICONS = {
            R.drawable.car_settings, R.drawable.video_settings, R.drawable.audio_settings,
            R.drawable.connectivity_settings, R.drawable.keymap_settings, R.drawable.advanced_settings,
            R.drawable.test_settings
    };
    private static final int[] NAVIGATION_TITLES = {
            R.string.car_settings, R.string.video_settings, R.string.audio_settings, R.string.conn_settings,
            R.string.keymap_settings, R.string.honda_settings, R.string.test_settings
    };
    /**
     * The section open when the screen was left, and how far down it was:
     * where it opens again. In the preferences, because a test that restarts
     * Android Auto with "Esci" ends the app's process too.
     */
    public static final String LAST_SECTION = "settings_last_section";
    public static final String LAST_SCROLL = "settings_last_scroll";
    /** The place of "Prove" in the rail: a test build opens the settings there the first time. */
    public static final int SECTION_TESTS = 6;
    private static final int SECTION_COUNT = BuildConfig.DEBUG ? NAVIGATION_IDS.length : SECTION_TESTS;
    private static final String STATE_VERSION = "settingsVersion";
    private View.OnKeyListener keyListener_;
    private int selectedNavigationId_ = R.id.car_settings;
    private Ui.Palette palette_;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Old saved fragment state can point at a removed test page.
        if (savedInstanceState != null && savedInstanceState.getInt(STATE_VERSION) != BuildConfig.VERSION_CODE) {
            savedInstanceState = null;
        }
        super.onCreate(savedInstanceState);
        AppLocale.apply(this);
        setContentView(R.layout.activity_settings);

        if (BuildConfig.DEBUG) findViewById(R.id.test_settings).setVisibility(View.VISIBLE);
        Button back = findViewById(R.id.settingsBackBtn);
        back.setOnClickListener(v -> onBackPressed());
        Ui.pressFeedback(back);
        for (int i = 0; i < SECTION_COUNT; i++) {
            final int section = i;
            findViewById(NAVIGATION_IDS[i]).setOnClickListener(v -> showSection(section, 0));
        }

        if (savedInstanceState != null) {
            selectedNavigationId_ = savedInstanceState.getInt(SELECTED_NAVIGATION_ID, R.id.car_settings);
        }
        applyTheme();
        if (savedInstanceState == null) {
            // Where it was left: during a test this screen is opened again and again.
            final Settings.Base store = Settings.instance().advanced;
            int section = 0;
            int scrollY = 0;
            try {
                section = store.get(LAST_SECTION, 0);
                scrollY = store.get(LAST_SCROLL, 0);
            } catch (RuntimeException e) {
                // A preference of another type: the first section, from the top.
            }
            if (section < 0 || section >= SECTION_COUNT) {
                section = 0;
                scrollY = 0;
            }
            showSection(section, Math.max(0, scrollY));
        } else {
            ((TextView) findViewById(R.id.settingsTitle)).setText(titleForNavigation(selectedNavigationId_));
            renderNavigation();
            showSelectedInRail();
        }
    }

    private static Fragment fragmentFor(int section) {
        switch (section) {
            case 1:
                return new VideoFragment();
            case 2:
                return new AudioFragment();
            case 3:
                return new ConnectivityFragment();
            case 4:
                return new KeymapFragment();
            case 5:
                return new HondaFragment();
            case SECTION_TESTS:
                return BuildConfig.DEBUG ? new TestFragment() : new CarFragment();
            default:
                return new CarFragment();
        }
    }

    private static int sectionOf(int navigationId) {
        for (int i = 0; i < SECTION_COUNT; i++) {
            if (NAVIGATION_IDS[i] == navigationId) {
                return i;
            }
        }
        return 0;
    }

    private void showSection(final int section, final int scrollY) {
        selectedNavigationId_ = NAVIGATION_IDS[section];
        Settings.instance().advanced.set(LAST_SECTION, section);
        ((TextView) findViewById(R.id.settingsTitle)).setText(NAVIGATION_TITLES[section]);
        renderNavigation();
        showSelectedInRail();
        final View scroll = findViewById(R.id.settingsScroll);
        scroll.scrollTo(0, 0);
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.main_content, fragmentFor(section))
                .commit();
        if (scrollY > 0) {
            // Once the section is in and laid out: before, there is nothing to scroll.
            final ViewGroup content = findViewById(R.id.main_content);
            content.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                private int passes_;

                @Override
                @SuppressWarnings("deprecation")
                public void onGlobalLayout() {
                    final boolean ready = content.getChildCount() > 0 && content.getHeight() > 0;
                    if (ready || ++passes_ > 20) {
                        content.getViewTreeObserver().removeGlobalOnLayoutListener(this);
                    }
                    if (ready && selectedNavigationId_ == NAVIGATION_IDS[section]) {
                        scroll.scrollTo(0, scrollY);
                    }
                }
            });
        }
    }

    /** On a screen too low for the whole rail, the section that is open is scrolled into view. */
    private void showSelectedInRail() {
        final View rail = findViewById(R.id.settingsNavScroll);
        rail.post(() -> {
            final View item = findViewById(selectedNavigationId_);
            if (item == null || rail.getHeight() <= 0) {
                return;
            }
            if (item.getBottom() > rail.getScrollY() + rail.getHeight()) {
                rail.scrollTo(0, item.getBottom() - rail.getHeight());
            } else if (item.getTop() < rail.getScrollY()) {
                rail.scrollTo(0, item.getTop());
            }
        });
    }

    @Override
    protected void onPause() {
        Settings.instance().advanced.set(LAST_SCROLL, findViewById(R.id.settingsScroll).getScrollY());
        super.onPause();
    }

    @SuppressWarnings("deprecation")
    private void applyTheme() {
        palette_ = Ui.palette(this);
        Ui.Palette p = palette_;
        findViewById(R.id.settingsRoot).setBackgroundColor(p.bg);
        findViewById(R.id.settingsNav).setBackgroundColor(p.rail);
        findViewById(R.id.settingsNavDivider).setBackgroundColor(p.hairline);
        findViewById(R.id.settingsContent).setBackgroundColor(p.bg);
        findViewById(R.id.main_content).setBackgroundColor(p.bg);
        ((TextView) findViewById(R.id.settingsTitle)).setTextColor(p.text);
        ((TextView) findViewById(R.id.settingsSubtitle)).setTextColor(p.muted);

        Button back = findViewById(R.id.settingsBackBtn);
        back.setBackgroundDrawable(Ui.quietButton(this, p, 12));
        back.setTextColor(p.text);
        renderNavigation();
    }

    @SuppressWarnings("deprecation")
    private void renderNavigation() {
        if (palette_ == null) {
            return;
        }
        Ui.Palette p = palette_;
        int iconSize = Ui.dp(this, 22);
        for (int i = 0; i < SECTION_COUNT; i++) {
            boolean selected = NAVIGATION_IDS[i] == selectedNavigationId_;
            TextView item = findViewById(NAVIGATION_IDS[i]);
            if (selected) {
                item.setBackgroundDrawable(Ui.rounded(this, p.selected, 12, 0));
            } else {
                GradientDrawable idle = new GradientDrawable();
                idle.setColor(0x00000000);
                item.setBackgroundDrawable(Ui.pressable(idle, Ui.rounded(this, p.surface, 12, 0)));
            }
            item.setTextColor(selected ? p.text : p.body);
            item.setSelected(selected);
            Drawable icon = androidx.core.content.ContextCompat.getDrawable(this, NAVIGATION_ICONS[i]).mutate();
            icon.setColorFilter(selected ? p.accent : p.body, PorterDuff.Mode.SRC_IN);
            icon.setBounds(0, 0, iconSize, iconSize);
            item.setCompoundDrawables(icon, null, null, null);
        }
    }

    private int titleForNavigation(int navigationId) {
        return NAVIGATION_TITLES[sectionOf(navigationId)];
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt(STATE_VERSION, BuildConfig.VERSION_CODE);
        outState.putInt(SELECTED_NAVIGATION_ID, selectedNavigationId_);
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onBackPressed() {
        setResult(Activity.RESULT_OK, new Intent());
        super.onBackPressed();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (Log.isDebug()) Log.d(TAG, "onKeyDown: " + keyCode);
        return keyListener_ != null ? keyListener_.onKey(null, keyCode, event) : super.onKeyDown(keyCode, event);
    }

    @Override
    public void setOnKeyListener(View.OnKeyListener listener) {
        keyListener_ = listener;
    }
}
