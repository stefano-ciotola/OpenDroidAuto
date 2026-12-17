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
    public void theProfilesAreTheSevenOfTheScreenInItsOrder() {
        final String[] ids = {TestProfiles.BASE, TestProfiles.ANSWER, TestProfiles.FOCUS, TestProfiles.BOTH,
                TestProfiles.VIDEO, TestProfiles.ECHO, TestProfiles.NORMAL};
        assertEquals(ids.length, TestProfiles.all().size());
        for (int i = 0; i < ids.length; i++) {
            assertEquals(ids[i], TestProfiles.all().get(i).id);
            assertEquals(i, TestProfiles.indexOf(TestProfiles.all().get(i)));
        }
        assertNull(TestProfiles.byId("nothing"));
        assertEquals(-1, TestProfiles.indexOf(null));
    }

    @Test
    public void theAppsOwnDefaultsAreBaseButForTheHondasVoiceMode() {
        // Logs and statistics on, every test off, but the Honda's voice mode
        // for the microphone is off until a profile (or the build) sets it.
        assertNull(TestProfiles.active(store_));
        store_.putBoolean(Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR, true);
        assertSame(profile(TestProfiles.BASE), TestProfiles.active(store_));
    }

    @Test
    public void baseSetsEverySwitchAndTheTestProfilesChangeOneOfThem() {
        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Advanced.ADVANCED_ENABLED_DEBUG));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Video.VIDEO_STATS_OVERLAY));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Audio.MIC_ANSWER_FIRST));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Audio.MIC_ECHO_CANCEL));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Audio.MIC_FAST_CAPTURE));
        assertEquals(Integer.valueOf(0), store_.values.get(Settings.Audio.MIC_CHANNEL));
        assertEquals(Integer.valueOf(4), store_.values.get(Settings.Advanced.ADVANCED_LOG_LEVEL));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR));
        final Map<String, Object> base = new HashMap<>(store_.values);

        final String[][] oneChange = {
                {TestProfiles.ANSWER, Settings.Audio.MIC_ANSWER_FIRST},
                {TestProfiles.FOCUS, Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS},
                {TestProfiles.VIDEO, Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE},
                {TestProfiles.ECHO, Settings.Audio.MIC_ECHO_CANCEL},
        };
        for (String[] change : oneChange) {
            TestProfiles.apply(store_, profile(change[0]));
            final Map<String, Object> expected = new HashMap<>(base);
            expected.put(change[1], Boolean.TRUE);
            assertEquals(change[0], expected, store_.values);
            assertSame(profile(change[0]), TestProfiles.active(store_));
        }

        TestProfiles.apply(store_, profile(TestProfiles.BOTH));
        final Map<String, Object> both = new HashMap<>(base);
        both.put(Settings.Audio.MIC_ANSWER_FIRST, Boolean.TRUE);
        both.put(Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS, Boolean.TRUE);
        assertEquals(both, store_.values);
        assertSame(profile(TestProfiles.BOTH), TestProfiles.active(store_));

        TestProfiles.apply(store_, profile(TestProfiles.BASE));
        assertEquals(base, store_.values);
    }

    @Test
    public void normalUseWritesNothingAndDrawsNothingAndLeavesTheTestsForSiriAlone() {
        TestProfiles.apply(store_, profile(TestProfiles.BOTH));
        TestProfiles.apply(store_, profile(TestProfiles.NORMAL));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Advanced.ADVANCED_ENABLED_DEBUG));
        assertEquals(Integer.valueOf(6), store_.values.get(Settings.Advanced.ADVANCED_LOG_LEVEL));
        assertEquals(Boolean.FALSE, store_.values.get(Settings.Video.VIDEO_STATS_OVERLAY));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Audio.MIC_ECHO_CANCEL));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR));
        // Not its business: they stay as the tests left them.
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Audio.MIC_ANSWER_FIRST));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS));
        assertSame(profile(TestProfiles.NORMAL), TestProfiles.active(store_));
        assertTrue(profile(TestProfiles.NORMAL).size() < profile(TestProfiles.BASE).size());
    }

    @Test
    public void aSwitchChangedByHandLeavesNoProfileActive() {
        TestProfiles.apply(store_, profile(TestProfiles.ANSWER));
        store_.putBoolean(Settings.Audio.MIC_FAST_CAPTURE, true);
        assertNull(TestProfiles.active(store_));
        assertFalse(TestProfiles.matches(store_, profile(TestProfiles.ANSWER)));
        store_.putBoolean(Settings.Audio.MIC_FAST_CAPTURE, false);
        assertSame(profile(TestProfiles.ANSWER), TestProfiles.active(store_));
    }

    @Test
    public void applyingSaysWhenAndroidAutoHasToStartAgain() {
        // From the defaults Base changes nothing that is read at the start.
        assertFalse(TestProfiles.apply(store_, profile(TestProfiles.BASE)));
        // The microphone's answer and the echo canceller count at once.
        assertFalse(TestProfiles.apply(store_, profile(TestProfiles.ANSWER)));
        assertFalse(TestProfiles.apply(store_, profile(TestProfiles.ECHO)));
        // The audio focus answer and the decoder are read when the session starts.
        assertTrue(TestProfiles.apply(store_, profile(TestProfiles.FOCUS)));
        assertFalse("the same profile again changes nothing", TestProfiles.apply(store_, profile(TestProfiles.FOCUS)));
        assertTrue("leaving it too", TestProfiles.apply(store_, profile(TestProfiles.BASE)));
        assertTrue(TestProfiles.apply(store_, profile(TestProfiles.VIDEO)));
        assertTrue("the statistics over the projection as well", TestProfiles.apply(store_, profile(TestProfiles.NORMAL)));
        assertTrue(profile(TestProfiles.FOCUS).touchesSession());
    }

    @Test
    public void theBuildsOwnProfileIsAppliedOnceForEachNumber() {
        store_.putBoolean(Settings.Audio.MIC_ECHO_CANCEL, true);
        store_.putBoolean(Settings.Video.VIDEO_STATS_OVERLAY, false);

        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.BASE, 1));
        assertSame(profile(TestProfiles.BASE), TestProfiles.active(store_));

        // Changed by hand afterwards: the same build leaves it alone at the next start.
        store_.putBoolean(Settings.Audio.MIC_ECHO_CANCEL, true);
        assertFalse(TestProfiles.applyOnce(store_, TestProfiles.BASE, 1));
        assertEquals(Boolean.TRUE, store_.values.get(Settings.Audio.MIC_ECHO_CANCEL));

        // A later build with a higher number applies its own.
        assertTrue(TestProfiles.applyOnce(store_, TestProfiles.NORMAL, 2));
        assertSame(profile(TestProfiles.NORMAL), TestProfiles.active(store_));
        assertFalse(TestProfiles.applyOnce(store_, TestProfiles.NORMAL, 2));

        // An unknown profile changes nothing but is not tried again either.
        final Map<String, Object> before = new HashMap<>(store_.values);
        assertFalse(TestProfiles.applyOnce(store_, "nothing", 3));
        before.put(TestProfiles.APPLIED_VERSION, 3);
        assertEquals(before, store_.values);
    }

    @Test
    public void thisBuildStartsOnAProfileThatExists() {
        assertNotNull(TestProfiles.byId(TestProfiles.BUILD_PROFILE));
        assertTrue(TestProfiles.BUILD_VERSION >= 1);
    }

    @Test
    public void theGuidedStepsNameProfilesThatExistAndKeepTheirAnswers() {
        assertEquals(11, TestGuide.steps().size());
        for (TestGuide.Step step : TestGuide.steps()) {
            if (step.profile != null) {
                assertNotNull(step.id, TestProfiles.byId(step.profile));
            }
            assertTrue(step.id, step.answers() >= 2);
            assertEquals(-1, TestGuide.answer(store_, step));
            assertEquals("-", step.word(-1));
            assertEquals("-", step.word(step.answers()));
        }
        assertEquals(0, TestGuide.answered(store_));

        final TestGuide.Step siriA = TestGuide.steps().get(5);
        assertEquals("siriA", siriA.id);
        assertEquals(TestProfiles.ANSWER, siriA.profile);
        // 19:52 UTC on 17 December 2026.
        final long at = 1797537120000L;
        TestGuide.answer(store_, siriA, 1, at, profile(TestProfiles.ANSWER));
        assertEquals(1, TestGuide.answer(store_, siriA));
        assertEquals("siriA=cut", TestGuide.word(store_, siriA));
        assertEquals(1, TestGuide.answered(store_));

        final TestGuide.Step beeps = TestGuide.steps().get(2);
        assertEquals(TestGuide.BEEP_PLAIN, beeps.kind);
        assertEquals(5, beeps.answers());
        TestGuide.answer(store_, beeps, 2, at + 180000L, null);

        // An answer that does not exist is not kept.
        TestGuide.answer(store_, siriA, 7, at, null);
        assertEquals(1, TestGuide.answer(store_, siriA));

        final String summary = TestGuide.summary(store_, TimeZone.getTimeZone("UTC"));
        final String[] lines = summary.split("\n");
        assertEquals(11, lines.length);
        assertEquals("mic=-", lines[0]);
        assertEquals("beep0=2 (custom, 19:55)", lines[2]);
        assertEquals("siriA=cut (answer, 19:52)", lines[5]);
        assertEquals("echo=-", lines[10]);

        TestGuide.clear(store_);
        assertEquals(0, TestGuide.answered(store_));
        assertEquals("siriA=-", TestGuide.word(store_, siriA));
    }
}
