package it.smg.hu.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import it.smg.libs.common.ILog;

/**
 * The profiles of Impostazioni > Prove: each one is a value for every switch
 * a test in the car depends on, applied in one tap. A test then starts from a
 * known state and changes one thing against "Base", instead of whatever the
 * switches were left on the time before.
 *
 * "Base" has the logs and the statistics on and everything else as the car
 * has shown it works; "Antieco" is Base with the echo canceller, the one
 * test left for a profile; "Uso normale" is how the car is driven: nothing
 * written, nothing drawn over the projection.
 *
 * What the evening of 17 December 2026 settled is in all three: the decoder
 * shows each frame as soon as it is decoded (fifty minutes clean, 2 ms where
 * it was 50), and the two tests against Siri's lost first words (answering
 * the phone before opening the microphone, giving the audio focus as a
 * factory unit does) are off: with either or both, the box still started
 * the voice one second after asking, already cut. Their profiles are gone.
 *
 * The Honda's voice mode for the microphone and the microphone's gain are
 * not a profile's to decide: the microphone test (MicCheck) lets the driver
 * choose them by ear, and a profile set afterwards must not undo that.
 *
 * A build can apply one profile by itself the first time it starts
 * (BUILD_PROFILE, BUILD_VERSION), with the values it wants to start from
 * for what no profile decides (BUILD_RESETS): the app installs over the old
 * one and keeps its preferences, so new defaults alone would change nothing
 * in the car.
 *
 * No Android classes: the values live behind Store (the preferences in the
 * app, a map in the tests).
 */
public final class TestProfiles {

    /** Where the values live. */
    public interface Store {
        boolean getBoolean(String key, boolean fallback);

        int getInt(String key, int fallback);

        void putBoolean(String key, boolean value);

        void putInt(String key, int value);
    }

    public static final String BASE = "base";
    public static final String ECHO = "echo";
    public static final String NORMAL = "normal";

    /** The profile this build applies by itself at its first start, and its number: a higher one applies again. */
    public static final String BUILD_PROFILE = BASE;
    public static final int BUILD_VERSION = 3;
    static final String APPLIED_VERSION = "test_profile_version";

    /** The Honda's voice mode for the microphone (Settings.Advanced), the silence before the voice and the microphone's gain (Settings.Audio). */
    public static final String VOICE_MODE = "carvoicemode";
    public static final String LEAD_IN = "voice_lead_in_ms";
    public static final String MIC_GAIN = "mic_gain_db";

    /**
     * What the build starts from for the values no profile decides, set
     * with its profile and once only:
     * - the voice mode on: every opening of the microphone that brought a
     *   voice in the car had it on (17 December 2026, a call and Siri);
     *   without it the microphone brings only a murmur (6 December: peak
     *   -39 dB). The build of 18 December switched it off, and with that
     *   alone Siri could not have heard the driver;
     * - no silence before the voice: the beeps of 17 December were all heard
     *   without it, so the Honda does not cut a sound's beginning, and a
     *   silence makes the voice's output open in the very moment the
     *   microphone starts, which is when a recording has hung;
     * - no gain, and the guided tests from their first step.
     */
    private static final String[] RESET_FLAGS_ON = {VOICE_MODE};
    private static final String[] RESET_NUMBERS_ZERO = {LEAD_IN, MIC_GAIN, "test_step"};

    private static final int LOG_INFO = ILog.DEFAULT_LOG_LEVEL;
    /** android.util.Log.ERROR. */
    private static final int LOG_ERROR = 6;

    /** One switch the profiles decide. */
    private static final class Entry {
        final String key;
        final boolean number;
        final int fallback;
        /** Read only when Android Auto starts: a change counts from the next start. */
        final boolean session;

        Entry(String key, boolean number, int fallback, boolean session) {
            this.key = key;
            this.number = number;
            this.fallback = fallback;
            this.session = session;
        }
    }

    private static final int DEBUG = 0;
    private static final int LEVEL = 1;
    private static final int PROTOCOL = 2;
    private static final int OVERLAY = 3;
    private static final int SHOW_AT_ONCE = 4;
    private static final int ANSWER_FIRST = 5;
    private static final int MATCH_FOCUS = 6;
    private static final int ECHO_CANCEL = 7;
    private static final int FAST_CAPTURE = 8;
    private static final int MIC_CHANNEL = 9;

    private static final Entry[] ENTRIES = {
            flag(Settings.Advanced.ADVANCED_ENABLED_DEBUG, Settings.Advanced.ADVANCED_ENABLED_DEBUG_DEFAULT_VALUE, false),
            number(Settings.Advanced.ADVANCED_LOG_LEVEL, Settings.Advanced.ADVANCED_LOG_LEVEL_DEFAULT_VALUE),
            flag(Settings.Advanced.ADVANCED_LOG_PROTOCOL, Settings.Advanced.ADVANCED_LOG_PROTOCOL_DEFAULT_VALUE, false),
            flag(Settings.Video.VIDEO_STATS_OVERLAY, Settings.Video.VIDEO_STATS_OVERLAY_DEFAULT_VALUE, true),
            flag(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE, Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE_DEFAULT_VALUE, true),
            flag(Settings.Audio.MIC_ANSWER_FIRST, Settings.Audio.MIC_ANSWER_FIRST_DEFAULT_VALUE, false),
            flag(Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS, Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS_DEFAULT_VALUE, true),
            flag(Settings.Audio.MIC_ECHO_CANCEL, Settings.Audio.MIC_ECHO_CANCEL_DEFAULT_VALUE, false),
            flag(Settings.Audio.MIC_FAST_CAPTURE, Settings.Audio.MIC_FAST_CAPTURE_DEFAULT_VALUE, false),
            number(Settings.Audio.MIC_CHANNEL, Settings.Audio.MIC_CHANNEL_DEFAULT_VALUE),
    };

    private static Entry flag(String key, boolean fallback, boolean session) {
        return new Entry(key, false, fallback ? 1 : 0, session);
    }

    private static Entry number(String key, int fallback) {
        return new Entry(key, true, fallback, false);
    }

    /** A named set of values; UNSET leaves a switch as it is. */
    public static final class Profile {
        static final int UNSET = Integer.MIN_VALUE;

        public final String id;
        private final int[] values_;

        Profile(String id, int[] values) {
            this.id = id;
            values_ = values;
        }

        /** True when a value this profile sets is read only at the start of Android Auto. */
        public boolean touchesSession() {
            for (int i = 0; i < ENTRIES.length; i++) {
                if (values_[i] != UNSET && ENTRIES[i].session) {
                    return true;
                }
            }
            return false;
        }

        /** How many switches it decides. */
        int size() {
            int size = 0;
            for (int value : values_) {
                if (value != UNSET) {
                    size++;
                }
            }
            return size;
        }
    }

    private static final List<Profile> ALL;

    static {
        final List<Profile> all = new ArrayList<>();
        all.add(new Profile(BASE, base()));
        all.add(new Profile(ECHO, with(base(), ECHO_CANCEL, 1)));
        all.add(new Profile(NORMAL, normal()));
        ALL = Collections.unmodifiableList(all);
    }

    private TestProfiles() {
    }

    private static int[] base() {
        final int[] values = new int[ENTRIES.length];
        values[DEBUG] = 1;
        values[LEVEL] = LOG_INFO;
        values[PROTOCOL] = 0;
        values[OVERLAY] = 1;
        values[SHOW_AT_ONCE] = 1;
        values[ANSWER_FIRST] = 0;
        values[MATCH_FOCUS] = 0;
        values[ECHO_CANCEL] = 0;
        values[FAST_CAPTURE] = 0;
        values[MIC_CHANNEL] = 0;
        return values;
    }

    private static int[] normal() {
        final int[] values = new int[ENTRIES.length];
        java.util.Arrays.fill(values, Profile.UNSET);
        values[DEBUG] = 0;
        values[LEVEL] = LOG_ERROR;
        values[PROTOCOL] = 0;
        values[OVERLAY] = 0;
        values[SHOW_AT_ONCE] = 1;
        values[ANSWER_FIRST] = 0;
        values[MATCH_FOCUS] = 0;
        // The echo canceller is left as the car's test left it: it has not
        // been through a real call yet.
        values[FAST_CAPTURE] = 0;
        values[MIC_CHANNEL] = 0;
        return values;
    }

    private static int[] with(int[] values, int entry, int value) {
        values[entry] = value;
        return values;
    }

    /**
     * What the switches read only at the start of Android Auto were when it
     * last started (one bit each, in the order of ENTRIES), -1 before the
     * first start.
     */
    private static volatile int sessionValues_ = -1;

    private static int sessionValues(Store store) {
        int values = 0;
        for (int i = 0; i < ENTRIES.length; i++) {
            if (ENTRIES[i].session && read(store, ENTRIES[i]) != 0) {
                values |= 1 << i;
            }
        }
        return values;
    }

    /** Android Auto is starting: what its switches say now is what it runs with until it is closed. */
    public static void sessionStarted(Store store) {
        sessionValues_ = sessionValues(store);
    }

    /**
     * True when a switch read only at the start of Android Auto has changed
     * since it started: what is on the screen is not what the switches say,
     * until it is started again. False before the first start.
     */
    public static boolean restartNeeded(Store store) {
        final int started = sessionValues_;
        return started >= 0 && started != sessionValues(store);
    }

    /** Every profile, in the order they are shown. */
    public static List<Profile> all() {
        return ALL;
    }

    /** The profile with this id, or null. */
    public static Profile byId(String id) {
        for (Profile profile : ALL) {
            if (profile.id.equals(id)) {
                return profile;
            }
        }
        return null;
    }

    /** Its place in all(), -1 for none (null included). */
    public static int indexOf(Profile profile) {
        return profile == null ? -1 : ALL.indexOf(profile);
    }

    private static int read(Store store, Entry entry) {
        return entry.number ? store.getInt(entry.key, entry.fallback)
                : store.getBoolean(entry.key, entry.fallback != 0) ? 1 : 0;
    }

    /** True when every switch the profile decides has the profile's value. */
    public static boolean matches(Store store, Profile profile) {
        for (int i = 0; i < ENTRIES.length; i++) {
            final int value = profile.values_[i];
            if (value != Profile.UNSET && read(store, ENTRIES[i]) != value) {
                return false;
            }
        }
        return true;
    }

    /** The profile the switches are on now, or null when they were changed by hand. */
    public static Profile active(Store store) {
        for (Profile profile : ALL) {
            if (matches(store, profile)) {
                return profile;
            }
        }
        return null;
    }

    /**
     * Sets every switch the profile decides. True when one that is read only
     * at the start of Android Auto changed: it counts from the next start.
     */
    public static boolean apply(Store store, Profile profile) {
        boolean session = false;
        for (int i = 0; i < ENTRIES.length; i++) {
            final int value = profile.values_[i];
            if (value == Profile.UNSET) {
                continue;
            }
            final Entry entry = ENTRIES[i];
            if (read(store, entry) != value) {
                session |= entry.session;
            }
            // Written even when equal: a value that was only a default becomes a stored one.
            if (entry.number) {
                store.putInt(entry.key, value);
            } else {
                store.putBoolean(entry.key, value != 0);
            }
        }
        return session;
    }

    /** Migrate just the Honda capture path, including installations where
     * the previous Base profile explicitly stored AEC off. Later choices win.
     * The Tegra audio policy groups sources 0, 1, 6 and 7 on the same input.
     * MIC requests no recognition or VoIP processing for our reference AEC. */
    public static void configureHondaMicOnce(Store store) {
        final String key = "honda_capture_configured";
        if (store.getBoolean(key, false)) return;
        store.putInt(Settings.Audio.MIC_SOURCE, android.media.MediaRecorder.AudioSource.MIC);
        store.putInt(Settings.Audio.MIC_SAMPLERATE, 16000);
        store.putInt(Settings.Audio.MIC_SAMPLESIZE, 16);
        store.putInt(Settings.Audio.MIC_CHANNELCOUNT, 1);
        store.putInt(Settings.Audio.MIC_CHANNEL, 0);
        store.putBoolean(Settings.Audio.MIC_FAST_CAPTURE, false);
        store.putBoolean(Settings.Audio.MIC_ANSWER_FIRST, false);
        store.putBoolean(Settings.Advanced.ADVANCED_USE_BT_MIC_VR, false);
        store.putBoolean(VOICE_MODE, true);
        store.putBoolean(Settings.Audio.MIC_ECHO_CANCEL, true);
        store.putInt(Settings.Audio.MIC_ECHO_DELAY_MS, -1);
        // Keep a higher gain already calibrated in the car.
        store.putInt(MIC_GAIN, Math.max(12, store.getInt(MIC_GAIN, 0)));
        store.putBoolean(key, true);
    }

    /**
     * The build's own profile, once: applied when the stored number is lower
     * than version, which is then stored. True when it was applied.
     */
    public static boolean applyOnce(Store store, String profileId, int version) {
        if (store.getInt(APPLIED_VERSION, 0) >= version) {
            return false;
        }
        final Profile profile = byId(profileId);
        if (profile != null) {
            apply(store, profile);
            for (String key : RESET_FLAGS_ON) {
                store.putBoolean(key, true);
            }
            for (String key : RESET_NUMBERS_ZERO) {
                store.putInt(key, 0);
            }
            // The steps changed with the build: an old answer would be about another test.
            TestGuide.clear(store);
        }
        store.putInt(APPLIED_VERSION, version);
        return profile != null;
    }
}
