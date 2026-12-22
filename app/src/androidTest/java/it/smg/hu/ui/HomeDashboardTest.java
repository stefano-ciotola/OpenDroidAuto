package it.smg.hu.ui;

import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import it.smg.hu.R;
import it.smg.hu.config.Settings;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isSelected;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class HomeDashboardTest {
    @Test
    public void dashboardShowsConnectionStatusWithoutPhone() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.statusTitle)).check(matches(isDisplayed()));
            onView(withId(R.id.usbStatus)).check(matches(isDisplayed()));
            onView(withId(R.id.settingsBtn)).check(matches(isDisplayed()));
            onView(withId(R.id.exitBtn)).check(matches(isDisplayed()));
        }
    }

    @Test
    public void startPanelLeavesRoomForStatusAndHeader() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.startPanel)).check((panel, error) -> {
                if (error != null) throw error;
                View status = panel.getRootView().findViewById(R.id.statusColumn);
                View settings = panel.getRootView().findViewById(R.id.settingsBtn);
                int[] start = new int[2];
                int[] header = new int[2];
                panel.getLocationOnScreen(start);
                settings.getLocationOnScreen(header);
                assertTrue(header[1] + settings.getHeight() <= start[1]);
                assertTrue(status.getWidth() > 0 && panel.getWidth() > 0);
                assertTrue(status.getRight() <= panel.getLeft());
            });
        }
    }

    @Test
    public void themeStartsDarkAndPersistsTheUserChoice() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(
                InstrumentationRegistry.getInstrumentation().getTargetContext());
        String key = Settings.Appearance.DARK_THEME;
        boolean hadTheme = prefs.contains(key);
        boolean previous = prefs.getBoolean(key, true);
        prefs.edit().remove(key).apply();
        try {
            try (ActivityScenario<SettingsActivity> ignored = ActivityScenario.launch(SettingsActivity.class)) {
                onView(withId(R.id.car_settings)).perform(click());
                onView(withId(R.id.theme_dark)).check(matches(isSelected()));
                onView(withId(R.id.theme_light)).perform(click());
            }
            try (ActivityScenario<SettingsActivity> ignored = ActivityScenario.launch(SettingsActivity.class)) {
                onView(withId(R.id.car_settings)).perform(click());
                onView(withId(R.id.theme_light)).check(matches(isSelected()));
            }
        } finally {
            if (hadTheme) prefs.edit().putBoolean(key, previous).apply();
            else prefs.edit().remove(key).apply();
        }
    }

    @Test
    public void settingsShowVoiceAndEchoControls() {
        try (ActivityScenario<SettingsActivity> ignored = ActivityScenario.launch(SettingsActivity.class)) {
            onView(withId(R.id.settingsNav)).check(matches(isDisplayed()));
            onView(withId(R.id.audio_settings)).perform(click());
            onView(withId(R.id.voice_gain)).check(matches(isDisplayed()));
            onView(withId(R.id.call_echo)).check(matches(isDisplayed()));
            onView(withId(R.id.mic_gain)).check(matches(isDisplayed()));
        }
    }
}
