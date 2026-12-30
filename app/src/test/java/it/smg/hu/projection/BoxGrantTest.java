package it.smg.hu.projection;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

public class BoxGrantTest {
    private final BoxGrant grant = new BoxGrant();
    private long now = 123456L;

    @Before public void setUp() {
        AudioStats.resetForTest();
        AudioStats.setClockForTest(() -> now);
    }

    @After public void tearDown() {
        AudioStats.setClockForTest(null);
        AudioStats.resetForTest();
    }

    private void begin(int type, String channel) {
        grant.observe(type, now);
        now += 1000;
        AudioStats.onStart(channel);
        now += 1400;
    }

    @Test public void prepareOnlyExplicitGuidanceOnAnAvailableRoute() {
        assertTrue(BoxGrant.prepareGuidance(3, 7, true, false, 0));
        assertFalse(BoxGrant.prepareGuidance(2, 2, true, false, 0));
        assertFalse(BoxGrant.prepareGuidance(1, 1, true, false, 0));
        assertFalse(BoxGrant.prepareGuidance(3, 1, true, false, 0));
        assertFalse(BoxGrant.prepareGuidance(3, 7, false, false, 0));
        assertFalse(BoxGrant.prepareGuidance(3, 7, true, true, 0));
        assertFalse(BoxGrant.prepareGuidance(3, 7, true, false, 250));
    }

    @Test public void releaseScanDetectsSustainedDigitalSilenceWithoutTrace() {
        String name = "MediaAudioOutput";
        AudioStats.configure(name, 48000, 2, 16, 11);
        grant.observe(1, now);
        now += 1000;
        AudioStats.onStart(name);
        byte[] pcm = new byte[8192];
        pcm[0] = -3;
        pcm[1] = -1;
        for (int i = 0; i < 33; i++) {
            assertTrue(AudioStats.observeStartup(name, pcm));
            now += 42;
        }
        assertTrue(grant.claim(1, now, true, false));
        assertEquals(AudioStats.StartProblem.DIGITAL_SILENCE, grant.problem());
        assertFalse(grant.claim(1, now, true, false));
    }

    @Test public void releaseScanStopsOnQuietAudioAndResetsBetweenPrompts() {
        String name = "SpeechAudioOutput";
        AudioStats.configure(name, 16000, 1, 16, 15);
        for (int sample : new int[]{4, -4, -32768, 32767}) {
            grant.observe(3, now);
            now += 200;
            AudioStats.onStart(name);
            byte[] pcm = new byte[2048];
            for (int i = 0; i < 32; i++) {
                assertTrue(AudioStats.observeStartup(name, pcm));
                now += 64;
            }
            pcm[2046] = (byte) sample;
            pcm[2047] = (byte) (sample >> 8);
            assertFalse(AudioStats.observeStartup(name, pcm));
            assertFalse(grant.claim(3, now + 152, true, false));
            AudioStats.onStop(name);
        }
    }

    @Test public void releaseScanIsBoundedEvenIfNoSoundArrives() {
        AudioStats.configure("system", 16000, 1, 16, 15);
        AudioStats.onStart("system");
        now += 3501;
        assertFalse(AudioStats.observeStartup("system", new byte[2048]));
    }

    @Test public void delayedMusicAllowsOnlyOneConfirmation() {
        begin(1, "MediaAudioOutput");
        assertTrue(grant.claim(1, now, true, false));
        assertFalse(grant.claim(1, now, true, false));
        AudioStats.onStop("media");
        begin(1, "media");
        assertFalse(grant.claim(1, now, true, false));
        AudioStats.onStop("media");
        now += 30000;
        begin(1, "media");
        assertTrue(grant.claim(1, now, true, false));
    }

    @Test public void speechAndSystemCanBothCarryGuidance() {
        begin(3, "SpeechAudioOutput");
        assertTrue(grant.claim(3, now, true, false));
        AudioStats.onStop("speech");
        now += 30000;
        begin(3, "SystemAudioOutput");
        assertTrue(grant.claim(3, now, true, false));
    }

    @Test public void oneSilentPacketDoesNotJustifyRetry() {
        begin(1, "media");
        AudioStats.onPacket("media", new byte[8192], false);
        assertFalse(grant.claim(1, now, true, false));
        AudioStats.onStop("media");
        begin(1, "media");
        assertTrue(grant.claim(1, now, true, false));
    }

    private void quietStart(String name, int request, int rate, int channels, int peak) {
        AudioStats.configure(name, rate, channels, 16, 15);
        grant.observe(request, now);
        now += 1000;
        AudioStats.onStart(name);
        byte[] pcm = new byte[rate * channels * 2 / 10];
        pcm[0] = (byte) peak;
        for (int i = 0; i < 14; i++) {
            AudioStats.onPacket(name, pcm, false);
            pcm[0] = 0;
            now += 100;
        }
    }

    @Test public void christmasMorningGuidanceAtNoiseFloorIsRetriedOnce() {
        AudioStats.configure("speech", 16000, 1, 16, 15);
        grant.observe(3, now);
        now += 206; // 200 ms to START, 6 ms to first packet
        AudioStats.onStart("speech");
        byte[] packet = new byte[2048];
        packet[0] = 1;
        for (int i = 0; i < 34; i++) {
            AudioStats.onPacket("speech", packet, false);
            now += 64;
        }
        now += 18;
        assertTrue(grant.claim(3, now, true, false));
        assertEquals(AudioStats.StartProblem.DIGITAL_SILENCE, grant.problem());
        assertFalse(grant.claim(3, now, true, false));
    }

    @Test public void silenceCountsFramesForStereoMusicAndSystemPrompts() {
        quietStart("media", 1, 48000, 2, 0);
        assertTrue(grant.claim(1, now, true, false));
        assertEquals(AudioStats.StartProblem.DIGITAL_SILENCE, grant.problem());
        quietStart("system", 3, 16000, 1, 3);
        assertTrue(grant.claim(3, now, true, false));
    }

    @Test public void aQuietIntroductionOrALateFirstSoundIsProtected() {
        quietStart("media", 1, 48000, 2, 4);
        assertFalse(grant.claim(1, now, true, false));
        quietStart("speech", 3, 16000, 1, 0);
        AudioStats.onPacket("speech", new byte[]{0, 20}, false);
        assertFalse(grant.claim(3, now, true, false));
    }

    @Test public void noRefreshForStaleSilenceMicOrInterruption() {
        quietStart("speech", 3, 16000, 1, 0);
        assertFalse(grant.claim(3, now + 500, true, false));
        AudioStats.onStop("speech");
        quietStart("speech", 3, 16000, 1, 1);
        assertFalse(grant.claim(3, now, true, true));
        quietStart("media", 1, 48000, 2, 0);
        assertFalse(grant.claim(1, now, false, false));
    }

    @Test public void silentBurstNeedsRealDurationAndEnoughFrames() {
        AudioStats.configure("speech", 16000, 1, 16, 15);
        begin(3, "speech");
        AudioStats.onPacket("speech", new byte[64000], false);
        assertFalse(grant.claim(3, now, true, false));
        AudioStats.onStop("speech");
        grant.observe(3, now);
        AudioStats.onStart("speech");
        AudioStats.onPacket("speech", new byte[640], false);
        now += 2400;
        AudioStats.onPacket("speech", new byte[640], false);
        assertFalse(grant.claim(3, now, true, false));
    }

    @Test public void neverReassertReleasedChangedStoppedOrBrokenStreams() {
        begin(1, "media");
        grant.observe(4, now);
        assertFalse(grant.claim(1, now, true, false));
        grant.observe(3, now);
        assertFalse(grant.claim(1, now, true, false));
        assertFalse(grant.claim(3, now + 2400, true, false));
        AudioStats.onStop("media");
        begin(1, "media");
        AudioStats.onStop("media");
        assertFalse(grant.claim(1, now, true, false));
        begin(1, "media");
        AudioStats.onTrackFailed("media", "server");
        assertFalse(grant.claim(1, now, true, false));
    }

    @Test public void neverDuringMicCallOrHondaInterruption() {
        begin(3, "speech");
        assertFalse(grant.claim(3, now, true, true));
        AudioStats.onStop("speech");
        begin(2, "speech");
        assertFalse(grant.claim(2, now, true, false));
        begin(1, "media");
        assertFalse(grant.claim(1, now, false, false));
    }

    @Test public void skipStaleGrantsAndChannelsStartedBeforeFocus() {
        begin(1, "media");
        assertFalse(grant.claim(1, now + 10000, true, false));
        grant.observe(1, now);
        now += 2400;
        assertFalse(grant.claim(1, now, true, false));
        grant.observe(3, now);
        now += 2350;
        AudioStats.onStart("speech");
        now += 50;
        assertFalse(grant.claim(3, now, true, false));
    }
}
