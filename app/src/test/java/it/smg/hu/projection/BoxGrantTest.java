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

    @Test public void anyPcmEvenDigitalSilenceCancelsTheRetry() {
        begin(1, "media");
        AudioStats.onPacket("media", new byte[8192], false);
        assertFalse(grant.claim(1, now, true, false));
        AudioStats.onStop("media");
        begin(1, "media");
        assertTrue(grant.claim(1, now, true, false));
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
