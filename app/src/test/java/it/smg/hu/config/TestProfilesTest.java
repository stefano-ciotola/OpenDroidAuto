package it.smg.hu.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

public class TestProfilesTest {

    /** Preferences in a map; what was never written reads as its fallback, as in the app. */
    static final class MapStore implements TestProfiles.Store {
        final Map<String, Object> values = new HashMap<>();
        int writes;

        @Override
        public boolean getBoolean(String key, boolean fallback) {
            final Object value = values.get(key);
            return value instanceof Boolean ? (Boolean) value : fallback;
        }

        @Override
        public int getInt(String key, int fallback) {
            final Object value = values.get(key);
            return value instanceof Integer ? (Integer) value : fallback;
        }

        @Override
        public void putBoolean(String key, boolean value) {
            values.put(key, value);
            writes++;
        }

        @Override
        public void putInt(String key, int value) {
            values.put(key, value);
            writes++;
        }
    }

    private MapStore store_;

    @Before
    public void setUp() {
        store_ = new MapStore();
    }

    private static TestProfiles.Profile profile(String id) {
        final TestProfiles.Profile profile = TestProfiles.byId(id);
        assertNotNull(id, profile);
        return profile;
    }

    @Test
    public void migratesThePreviousHondaBuildAndHonoursLaterChoices() {
        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        store_.putInt(Settings.Audio.MIC_SOURCE, 6);
        store_.putInt(Settings.Audio.MIC_CHANNELCOUNT, 2);
        store_.putBoolean(Settings.Advanced.ADVANCED_USE_BT_MIC_VR, true);
        store_.putInt(TestProfiles.APPLIED_VERSION, 3);
        store_.putInt(Settings.Audio.MEDIA_SAMPLERATE, 44100);
        store_.putBoolean(Settings.Advanced.ADVANCED_ENABLE_HONDA_INTEGRATION, false);
        store_.putBoolean(Settings.Audio.SPEECH_ENABLE_CHANNEL, false);
        store_.putBoolean(Settings.Video.VIDEO_STATS_EXPANDED, false);
        store_.putBoolean(Settings.Connectivity.CONN_AUTO_START, false);
        store_.putBoolean(Settings.Advanced.ADVANCED_HONDA_BLOCK_BT_VOICE, true);
        store_.putInt(TestProfiles.MIC_GAIN, 24);
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
        assertEquals(1, store_.getInt(Settings.Audio.MIC_SOURCE, -1));
        assertEquals(1, store_.getInt(Settings.Audio.MIC_CHANNELCOUNT, -1));
        assertEquals(16000, store_.getInt(Settings.Audio.MIC_SAMPLERATE, -1));
        assertEquals(12, store_.getInt(TestProfiles.MIC_GAIN, -1));
        assertFalse(store_.getBoolean(Settings.Advanced.ADVANCED_USE_BT_MIC_VR, true));
        assertTrue(store_.getBoolean(TestProfiles.VOICE_MODE, false));
        assertTrue(store_.getBoolean(Settings.Audio.MIC_ECHO_CANCEL, false));
        assertEquals(48000, store_.getInt(Settings.Audio.MEDIA_SAMPLERATE, -1));
        assertTrue(store_.getBoolean(Settings.Audio.SPEECH_ENABLE_CHANNEL, false));
        assertTrue(store_.getBoolean(Settings.Advanced.ADVANCED_ENABLE_HONDA_INTEGRATION, false));
        assertFalse(store_.getBoolean(Settings.Video.VIDEO_STATS_EXPANDED, false));
        assertTrue(store_.getBoolean(Settings.Connectivity.CONN_AUTO_START, false));
        assertFalse(store_.getBoolean(Settings.Advanced.ADVANCED_HONDA_BLOCK_BT_VOICE, true));
        store_.putBoolean(Settings.Audio.MIC_ECHO_CANCEL, false);
        store_.putInt(TestProfiles.MIC_GAIN, 0);
        final int writes = store_.writes;
        assertFalse(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
        assertEquals(writes, store_.writes);
    }

    @Test
    public void upgradeKeepsWorkingCaptureAndOpensTheSiriTestOnce() {
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.ECHO, 4));
        store_.putInt(Settings.Audio.MIC_ECHO_DELAY_MS, 276);
        store_.putInt(TestProfiles.MIC_GAIN, 18);
        for (String id : new String[]{"mic", "siribox"}) {
            TestGuide.answer(store_, TestGuide.step(id), 0, 0, profile(TestProfiles.ECHO),
                    TestGuide.Conditions.of(store_));
        }
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.ECHO, 5));
        assertEquals("siribox", TestGuide.steps().get(store_.getInt("test_step", 0)).id);
        assertEquals(0, TestGuide.answer(store_, TestGuide.step("mic")));
        assertEquals(-1, TestGuide.answer(store_, TestGuide.step("siribox")));
        assertEquals(276, store_.getInt(Settings.Audio.MIC_ECHO_DELAY_MS, -1));
        assertEquals(18, store_.getInt(TestProfiles.MIC_GAIN, 0));
        assertTrue(store_.getBoolean(Settings.Audio.MIC_ECHO_CANCEL, false));
        store_.putInt("test_step", 5);
        assertFalse(TestProfiles.applyOnce(store_, TestProfiles.ECHO, 5));
        assertEquals(5, store_.getInt("test_step", 0));
    }

    @Test
    public void theProfilesAreTheThreeOfTheScreenInItsOrder() {
        final String[] ids = {TestProfiles.BASE, TestProfiles.ECHO, TestProfiles.NORMAL};
        assertEquals(ids.length, TestProfiles.all().size());
        for (int i = 0; i < ids.length; i++) {
            assertEquals(ids[i], TestProfiles.all().get(i).id);
            assertEquals(i, TestProfiles.indexOf(TestProfiles.all().get(i)));
        }
        assertNull(TestProfiles.byId("nothing"));
        // The profiles of the tests that changed nothing in the car are gone.
        assertNull(TestProfiles.byId("answer"));
        assertNull(TestProfiles.byId("focus"));
        assertNull(TestProfiles.byId("video"));
        assertEquals(-1, TestProfiles.indexOf(null));
    }

    @Test
    public void theAppsOwnDefaultsAreBase() {
        // Logs and statistics on, each frame shown as soon as it is decoded, the tests off.
        assertSame(profile(TestProfiles.BASE), TestProfiles.active(store_));
    }

    @Test
    public void baseSetsEverySwitchAndTheEchoProfileChangesOne() {
        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Advanced.ADVANCED_ENABLED_DEBUG));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Video.VIDEO_STATS_OVERLAY));
        // What the drive of 17 December settled: the decoder's switch on, the two tests for Siri off.
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Audio.MIC_ANSWER_FIRST));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Audio.MIC_ECHO_CANCEL));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Audio.MIC_FAST_CAPTURE));
        assertEquals(Integer.valueOf(0), store_.values.get(Settings.Audio.MIC_CHANNEL));
        assertEquals(Integer.valueOf(4), store_.values.get(Settings.Advanced.ADVANCED_LOG_LEVEL));
        final Map<String, Object> base = new HashMap<>(store_.values);

        TestProfiles.apply(store_, profile(TestProfiles.ECHO));
        final Map<String, Object> expected = new HashMap<>(base);
        expected.put(Settings.Audio.MIC_ECHO_CANCEL, Boolean.TRUE);
        assertEquals(expected, store_.values);
        assertSame(profile(TestProfiles.ECHO), TestProfiles.active(store_));

        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        assertEquals(base, store_.values);
    }

    @Test
    public void whatTheMicrophoneTestChoosesIsNoProfilesToUndo() {
        // The Honda's voice mode, the gain and the silence before the voice
        // are chosen by ear in the car: no profile reads or writes them.
        store_.putBoolean(TestProfiles.VOICE_MODE, true);
        store_.putInt(TestProfiles.MIC_GAIN, 12);
        store_.putInt(TestProfiles.LEAD_IN, 300);
        assertSame(profile(TestProfiles.BASE), TestProfiles.active(store_));
        for (TestProfiles.Profile profile : TestProfiles.all()) {
            TestProfiles.apply(store_, profile);
            assertEquals(Boolean.TRUE, store_.values.get(TestProfiles.VOICE_MODE));
            assertEquals(Integer.valueOf(12), store_.values.get(TestProfiles.MIC_GAIN));
            assertEquals(Integer.valueOf(300), store_.values.get(TestProfiles.LEAD_IN));
        }
        // The names are the settings' own.
        assertEquals(Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR, TestProfiles.VOICE_MODE);
        assertEquals(Settings.Audio.MIC_GAIN_DB, TestProfiles.MIC_GAIN);
        assertEquals(Settings.Audio.VOICE_LEAD_IN, TestProfiles.LEAD_IN);
    }

    @Test
    public void normalUseWritesNothingAndDrawsNothingAndKeepsWhatTheCarSettled() {
        TestProfiles.apply(store_, profile(TestProfiles.ECHO));
        store_.putBoolean(Settings.Audio.MIC_ANSWER_FIRST, true);
        store_.putBoolean(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE, false);
        TestProfiles.apply(store_, profile(TestProfiles.NORMAL));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Advanced.ADVANCED_ENABLED_DEBUG));
        assertEquals(Integer.valueOf(6), store_.values.get(Settings.Advanced.ADVANCED_LOG_LEVEL));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Video.VIDEO_STATS_OVERLAY));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Audio.MIC_ANSWER_FIRST));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS));
        // The echo canceller stays as the test left it: it has not been through a real call.
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Audio.MIC_ECHO_CANCEL));
        assertSame(profile(TestProfiles.NORMAL), TestProfiles.active(store_));
    }

    @Test
    public void aSwitchChangedByHandLeavesNoProfileActive() {
        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        store_.putBoolean(Settings.Audio.MIC_FAST_CAPTURE, true);
        assertNull(TestProfiles.active(store_));
        store_.putBoolean(Settings.Audio.MIC_FAST_CAPTURE, false);
        assertSame(profile(TestProfiles.BASE), TestProfiles.active(store_));
    }

    @Test
    public void applyingSaysWhenAndroidAutoHasToStartAgain() {
        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        // The echo canceller is read each time the microphone opens.
        assertFalse(TestProfiles.apply(store_, profile(TestProfiles.ECHO)));
        assertFalse(TestProfiles.apply(store_, profile(TestProfiles.BASE)));
        // The statistics over the projection are drawn, or not, when it starts.
        assertTrue(TestProfiles.apply(store_, profile(TestProfiles.NORMAL)));
        assertFalse(TestProfiles.apply(store_, profile(TestProfiles.NORMAL)));
        assertTrue(TestProfiles.apply(store_, profile(TestProfiles.BASE)));
        assertTrue(profile(TestProfiles.BASE).touchesSession());
        assertTrue(profile(TestProfiles.NORMAL).touchesSession());
    }

    @Test
    public void theBuildsProfileIsAppliedOnceWithWhatItStartsFrom() {
        // The preferences of the build before (18 December 2026, which had
        // switched the voice mode off): a silence, a gain, a step, an answer.
        store_.putBoolean(TestProfiles.VOICE_MODE, false);
        store_.putInt(TestProfiles.LEAD_IN, 600);
        store_.putInt(TestProfiles.MIC_GAIN, 6);
        store_.putInt("test_step", 4);
        store_.putInt(TestProfiles.APPLIED_VERSION, 2);
        final TestGuide.Step mic = TestGuide.step("mic");
        TestGuide.answer(store_, mic, 0, 0, null, new TestGuide.Conditions(600, true, 0));
        store_.putBoolean(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE, false);

        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
        assertSame(profile(TestProfiles.NORMAL), TestProfiles.active(store_));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE));
        // The voice mode is back on: without it the microphone brings no voice.
        assertEquals(Boolean.TRUE, store_.values.get(TestProfiles.VOICE_MODE));
        assertEquals(Integer.valueOf(0), store_.values.get(TestProfiles.LEAD_IN));
        assertEquals(Integer.valueOf(12), store_.values.get(TestProfiles.MIC_GAIN));
        assertEquals(Integer.valueOf(0), store_.values.get("test_step"));
        assertEquals(-1, TestGuide.answer(store_, mic));
        assertEquals(0, TestGuide.answered(store_));

        // What the driver chooses afterwards stays at the next starts.
        store_.putBoolean(TestProfiles.VOICE_MODE, false);
        TestProfiles.apply(store_, profile(TestProfiles.ECHO));
        assertFalse(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
        assertEquals(Boolean.FALSE, store_.values.get(TestProfiles.VOICE_MODE));
        assertSame(profile(TestProfiles.ECHO), TestProfiles.active(store_));

        // A profile that does not exist is not applied, and not asked again.
        final MapStore other = new MapStore();
        assertFalse(TestProfiles.applyOnce(other, "nothing", 9));
        assertEquals(Integer.valueOf(9), other.values.get(TestProfiles.APPLIED_VERSION));
        assertFalse(TestProfiles.applyOnce(other, TestProfiles.BASE, 9));
        // Above the build that switched the voice mode off, so that this one is applied over it.
        assertTrue(TestProfiles.BUILD_VERSION >= 4);
    }

    @Test
    public void aProfileSetWhileAndroidAutoRunsNeedsANewStartOnlyForWhatIsReadThen() {
        // Before the first start nothing is running with other values.
        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        assertFalse(TestProfiles.restartNeeded(store_));

        TestProfiles.sessionStarted(store_);
        assertFalse(TestProfiles.restartNeeded(store_));

        // The echo canceller: read each time the microphone opens.
        TestProfiles.apply(store_, profile(TestProfiles.ECHO));
        assertFalse(TestProfiles.restartNeeded(store_));

        // The statistics over the projection: read when it starts...
        TestProfiles.apply(store_, profile(TestProfiles.NORMAL));
        assertTrue(TestProfiles.restartNeeded(store_));
        // ...and going back to what it started with needs nothing.
        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        assertFalse(TestProfiles.restartNeeded(store_));

        // The decoder's switch is read at the start as well.
        store_.putBoolean(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE, false);
        assertTrue(TestProfiles.restartNeeded(store_));
        TestProfiles.sessionStarted(store_);
        assertFalse(TestProfiles.restartNeeded(store_));
    }

    @Test
    public void cleanInstallRunsTheWholeGuideWithoutSwitchingProfilesOrReconnecting() {
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.ECHO, 5));
        TestProfiles.sessionStarted(store_);
        assertSame(profile(TestProfiles.ECHO), TestProfiles.active(store_));
        for (TestGuide.Step step : TestGuide.steps()) {
            if (step.profile != null) assertSame(step.id, TestProfiles.active(store_), profile(step.profile));
            assertTrue(store_.getBoolean(Settings.Audio.MIC_ECHO_CANCEL, false));
            assertFalse(step.id, TestProfiles.restartNeeded(store_));
        }
    }

    @Test
    public void theGuidedStepsNameProfilesThatExistAndKeepTheirAnswers() {
        final String[] ids = {"mictest", "mic", "call", "echo", "siribox", "scroll"};
        assertEquals(ids.length, TestGuide.steps().size());
        for (int i = 0; i < ids.length; i++) {
            final TestGuide.Step step = TestGuide.steps().get(i);
            assertEquals(ids[i], step.id);
            if (step.profile != null) {
                assertNotNull(step.id, TestProfiles.byId(step.profile));
            }
            assertTrue(step.id, step.answers() >= 2);
            assertEquals(-1, TestGuide.answer(store_, step));
        }
        // The microphone is tested by the head unit alone before anything is asked of the phone.
        assertEquals(TestGuide.MIC_CHECK, TestGuide.steps().get(0).kind);
        assertEquals(TestGuide.PLAIN, TestGuide.step("mic").kind);
        assertNull(TestGuide.step("nothing"));
        assertEquals(0, TestGuide.answered(store_));

        final TestGuide.Step call = TestGuide.step("call");
        assertEquals("call=-", TestGuide.word(store_, call));
        // 2026-12-17 19:52 UTC.
        final long at = 1797537120000L;
        TestGuide.answer(store_, call, 1, at, profile(TestProfiles.BASE), new TestGuide.Conditions(0, false, 6));
        assertEquals(1, TestGuide.answer(store_, call));
        assertEquals("call=late", TestGuide.word(store_, call));

        final TestGuide.Step micTest = TestGuide.step("mictest");
        TestGuide.answer(store_, micTest, 0, at + 180000L, null, new TestGuide.Conditions(0, true, 12));
        assertEquals(2, TestGuide.answered(store_));

        // An answer the step does not have is not kept.
        final TestGuide.Step mic = TestGuide.step("mic");
        TestGuide.answer(store_, mic, 7, at, null, new TestGuide.Conditions(0, false, 0));
        assertEquals(-1, TestGuide.answer(store_, mic));

        final String[] lines = TestGuide.summary(store_, TimeZone.getTimeZone("UTC")).split("\n");
        assertEquals(ids.length, lines.length);
        assertEquals("mictest=ok (custom, vr on, gain 12 dB, silence 0 ms, 19:55)", lines[0]);
        assertEquals("mic=-", lines[1]);
        assertEquals("call=late (base, vr off, gain 6 dB, silence 0 ms, 19:52)", lines[2]);
        assertEquals("echo=-", lines[3]);
        assertEquals("siribox=-", lines[4]);
        assertEquals("scroll=-", lines[5]);

        // The settings of the moment are read from the same store.
        store_.putBoolean(TestProfiles.VOICE_MODE, true);
        store_.putInt(TestProfiles.MIC_GAIN, 18);
        store_.putInt(TestProfiles.LEAD_IN, 300);
        assertEquals("vr on, gain 18 dB, silence 300 ms", TestGuide.Conditions.of(store_).describe());

        TestGuide.forget(store_, call);
        assertEquals(-1, TestGuide.answer(store_, call));
        TestGuide.clear(store_);
        assertEquals(0, TestGuide.answered(store_));
    }

    @Test
    public void combinedRoadBuildUpgradesWithoutResettingTheCar() {
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.NORMAL, 6));
        store_.putBoolean(DriveTrace.KEY, true);
        store_.putBoolean(Settings.Video.VIDEO_STATS_OVERLAY, true);
        store_.putBoolean(Settings.Advanced.ADVANCED_ENABLED_DEBUG, true);
        store_.putInt(TestProfiles.MIC_GAIN, 18);
        store_.putInt(Settings.Audio.MIC_ECHO_DELAY_MS, 192);
        store_.putInt(Settings.Audio.VOICE_GAIN_DB, 3);
        store_.putBoolean(Settings.Connectivity.CONN_AUTO_START, false);
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
        assertFalse(store_.getBoolean(DriveTrace.KEY, true));
        assertFalse(store_.getBoolean(Settings.Video.VIDEO_STATS_OVERLAY, true));
        assertFalse(store_.getBoolean(Settings.Advanced.ADVANCED_ENABLED_DEBUG, true));
        assertTrue(store_.getBoolean(Settings.Advanced.ROAD_VOICE_RECOVERY, false));
        assertEquals(18, store_.getInt(TestProfiles.MIC_GAIN, -1));
        assertEquals(192, store_.getInt(Settings.Audio.MIC_ECHO_DELAY_MS, -1));
        assertEquals(3, store_.getInt(Settings.Audio.VOICE_GAIN_DB, -1));
        assertTrue(store_.getBoolean(Settings.Audio.MIC_ECHO_CANCEL, false));
        assertFalse(store_.getBoolean(Settings.Connectivity.CONN_AUTO_START, true));
        assertFalse(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
    }

    @Test
    public void productionKeepsCalibrationAndSwitchesOffDiagnosticsOnce() {
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.ECHO, 5));
        store_.putBoolean(Settings.Connectivity.CONN_AUTO_START, false);
        store_.putInt(Settings.Audio.MIC_ECHO_DELAY_MS, 276);
        store_.putInt(TestProfiles.MIC_GAIN, 9);
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
        assertEquals(276, store_.getInt(Settings.Audio.MIC_ECHO_DELAY_MS, -1));
        assertEquals(9, store_.getInt(TestProfiles.MIC_GAIN, -1));
        assertTrue(store_.getBoolean(Settings.Audio.MIC_ECHO_CANCEL, false));
        assertFalse(store_.getBoolean(Settings.Connectivity.CONN_AUTO_START, true));
        assertFalse(store_.getBoolean(Settings.Video.VIDEO_STATS_OVERLAY, true));
        assertFalse(store_.getBoolean(Settings.Advanced.ADVANCED_ENABLED_DEBUG, true));
        store_.putBoolean(Settings.Advanced.ADVANCED_ENABLED_DEBUG, true);
        assertFalse(TestProfiles.applyOnce(store_, TestProfiles.BUILD_PROFILE, TestProfiles.BUILD_VERSION));
        assertTrue(store_.getBoolean(Settings.Advanced.ADVANCED_ENABLED_DEBUG, false));
    }
}
