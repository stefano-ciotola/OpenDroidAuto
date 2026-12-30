package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoiceHoldTest {

    @Test
    public void advanceNoticeCoversEveryMeasuredHondaStart() {
        for (int delay : new int[]{1007, 994, 1000, 1004, 1006, 1003, 995, 996, 996, 1001, 991, 1010, 998}) {
            VoiceHold hold = new VoiceHold();
            hold.prepare(100);
            assertFalse(hold.expired(100 + delay));
            assertTrue(hold.resume());
            hold.endPreparation(1200);
            assertFalse(hold.expired(3000));
            assertFalse(hold.holding());
        }
    }

    @Test
    public void aMissingSpeechStartCannotKeepTheSpeaker() {
        VoiceHold hold = new VoiceHold();
        hold.prepare(100);
        assertFalse(hold.keepWhileListening(1500, 2500));
        assertTrue(hold.expired(100 + VoiceHold.PREPARE_MS));
        assertFalse(hold.resume());
        hold.prepare(3000);
        hold.endPreparation(3200);
        assertTrue(hold.expired(3200));
        hold.hold(4000, 2500);
        hold.endPreparation(4100);
        assertFalse(hold.expired(4100));
    }

    @Test public void shortNavigationPreparationResumesOrExpires() {
        VoiceHold hold = new VoiceHold();
        hold.prepare(100, true);
        assertFalse(hold.expired(310));
        assertTrue(hold.resume());
        hold.endGuidance(320);
        assertFalse(hold.expired(321));
        hold.prepare(1000, true);
        assertTrue(hold.expired(1500));
        hold.prepare(2000, true);
        hold.endGuidance(2070);
        assertTrue(hold.expired(2070));
    }

    @Test public void supersedingVoiceSessionKeepsItsOwnLeadTime() {
        VoiceHold hold = new VoiceHold();
        hold.prepare(100, true);
        hold.promoteToVoice(200);
        hold.endGuidance(201);
        assertFalse(hold.expired(1200));
        assertTrue(hold.resume());
        hold.hold(1300, 1000);
        hold.promoteToVoice(1400);
        assertTrue(hold.expired(2300));
    }

    @Test
    public void silenceIsWholeFrames() {
        // Siri and the navigator: 16 kHz mono 16 bit, 32 bytes a millisecond.
        assertEquals(0, VoiceHold.silenceBytes(0, 16000, 1, 16));
        assertEquals(9600, VoiceHold.silenceBytes(300, 16000, 1, 16));
        assertEquals(19200, VoiceHold.silenceBytes(600, 16000, 1, 16));
        assertEquals(28800, VoiceHold.silenceBytes(900, 16000, 1, 16));
        // Music for comparison: 48 kHz stereo, 192 bytes a millisecond.
        assertEquals(3840, VoiceHold.silenceBytes(20, 48000, 2, 16));
        // 44.1 kHz: 441 frames in 10 ms, never half a frame.
        assertEquals(1764, VoiceHold.silenceBytes(10, 44100, 2, 16));
        assertEquals(0, VoiceHold.silenceBytes(300, 0, 1, 16));
    }

    @Test
    public void aSoundSoonAfterCarriesOn() {
        final VoiceHold hold = new VoiceHold();
        assertFalse(hold.resume());          // the first sound opens a fresh track
        hold.hold(10_000, 2500);             // "Cosa vuoi dire?" ends
        assertTrue(hold.holding());
        assertFalse(hold.expired(11_000));
        assertTrue(hold.resume());           // the next sound 1 s later: same track
        assertFalse(hold.holding());
        assertFalse(hold.expired(20_000));   // nothing to end any more
    }

    @Test
    public void theHoldEndsOnce() {
        final VoiceHold hold = new VoiceHold();
        hold.hold(10_000, 2500);
        assertFalse(hold.expired(12_499));
        assertTrue(hold.expired(12_500));
        assertFalse(hold.expired(12_600));
        assertFalse(hold.resume());          // too late: a fresh track, with its lead-in
    }

    @Test
    public void anOpenMicrophoneStretchesTheHold() {
        final VoiceHold hold = new VoiceHold();
        hold.hold(10_000, 2500);                          // "Cosa vuoi dire?" ends, Siri listens
        assertTrue(hold.keepWhileListening(11_000, 2500));   // still listening: until 13.5 s now
        assertFalse(hold.expired(12_600));
        assertTrue(hold.keepWhileListening(18_000, 2500));   // a long dictation
        assertFalse(hold.expired(20_000));
        assertTrue(hold.expired(20_500));                 // 2.5 s after the last time it was seen open
        assertFalse(hold.keepWhileListening(21_000, 2500));  // nothing to stretch any more
        assertFalse(hold.holding());
    }

    @Test
    public void aShorterStretchChangesNothing() {
        final VoiceHold hold = new VoiceHold();
        hold.hold(10_000, 2500);
        assertFalse(hold.keepWhileListening(10_000, 2500));  // the same end
        assertFalse(hold.keepWhileListening(10_500, 1000));  // an earlier one
        assertFalse(hold.expired(12_499));
        assertTrue(hold.expired(12_500));
    }

    @Test
    public void aMicrophoneThatNeverClosesDoesNotHoldForEver() {
        final VoiceHold hold = new VoiceHold();
        hold.hold(10_000, 2500);
        long now = 10_000;
        while (hold.keepWhileListening(now, 2500)  || now == 10_000) {
            now += 1000;
        }
        // Stretched for a minute and a half, then left to run out.
        assertEquals(10_000 + VoiceHold.MIC_EXTENDS_AT_MOST_MS, now);
        assertFalse(hold.expired(now + 1_400));
        assertTrue(hold.expired(now + 1_500));
    }

    @Test
    public void notHoldingNothingToStretch() {
        final VoiceHold hold = new VoiceHold();
        assertFalse(hold.keepWhileListening(5_000, 2500));
        assertFalse(hold.holding());
        hold.hold(10_000, 2500);
        hold.cancel();
        assertFalse(hold.keepWhileListening(10_500, 2500));
    }

    @Test
    public void theMicrophoneFlag() {
        VoiceHold.microphone(true);
        assertTrue(VoiceHold.microphoneOpen());
        VoiceHold.microphone(false);
        assertFalse(VoiceHold.microphoneOpen());
    }

    @Test
    public void stopCancelsIt() {
        final VoiceHold hold = new VoiceHold();
        hold.hold(10_000, 2500);
        hold.cancel();
        assertFalse(hold.holding());
        assertFalse(hold.expired(20_000));
    }
}
