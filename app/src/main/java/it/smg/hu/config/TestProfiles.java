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
 * "Base" has the tests off, the logs and statistics on and the microphone as
 * it worked in the car (the Honda's voice mode on); "A", "B", "A + B",
 * "Video F+" and "Antieco" are Base with one test on (two for A + B);
 * "Uso normale" is how the car is driven: nothing written, nothing drawn over
 * the projection. It leaves the tests for Siri and the video as they are,
 * until the car has said which of them stay.
 *
 * A build can apply one profile by itself the first time it starts
 * (BUILD_PROFILE, BUILD_VERSION): the app installs over the old one and keeps
 * its preferences, so new defaults alone would change nothing in the car.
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
    public static final String ANSWER = "answer";
    public static final String FOCUS = "focus";
    public static final String BOTH = "both";
    public static final String VIDEO = "video";
    public static final String ECHO = "echo";
    public static final String NORMAL = "normal";

    /** The profile this build applies by itself at its first start, and its number: a higher one applies again. */
    public static final String BUILD_PROFILE = BASE;
    public static final int BUILD_VERSION = 1;
    static final String APPLIED_VERSION = "test_profile_version";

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
    private static final int HONDA_VOICE_MODE = 10;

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
            // The Honda's own voice mode for the microphone: on, as in every
            // call and Siri that worked in the car (it starts once the
            // recording runs, AudioInput).
            flag(Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR_DEFAULT_VALUE, false),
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
        all.add(new Profile(ANSWER, with(base(), ANSWER_FIRST, 1)));
        all.add(new Profile(FOCUS, with(base(), MATCH_FOCUS, 1)));
        all.add(new Profile(BOTH, with(with(base(), ANSWER_FIRST, 1), MATCH_FOCUS, 1)));
        all.add(new Profile(VIDEO, with(base(), SHOW_AT_ONCE, 1)));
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
        values[SHOW_AT_ONCE] = 0;
        values[ANSWER_FIRST] = 0;
        values[MATCH_FOCUS] = 0;
        values[ECHO_CANCEL] = 0;
        values[FAST_CAPTURE] = 0;
        values[MIC_CHANNEL] = 0;
        values[HONDA_VOICE_MODE] = 1;
        return values;
    }

    private static int[] normal() {
        final int[] values = new int[ENTRIES.length];
        java.util.Arrays.fill(values, Profile.UNSET);
        values[DEBUG] = 0;
        values[LEVEL] = LOG_ERROR;
        values[PROTOCOL] = 0;
        values[OVERLAY] = 0;
        values[ECHO_CANCEL] = 1;
        values[FAST_CAPTURE] = 0;
        values[MIC_CHANNEL] = 0;
        values[HONDA_VOICE_MODE] = 1;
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
        }
        store.putInt(APPLIED_VERSION, version);
        return profile != null;
    }
}
