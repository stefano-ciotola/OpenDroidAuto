package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoiceHoldTest {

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
    public void stopCancelsIt() {
        final VoiceHold hold = new VoiceHold();
        hold.hold(10_000, 2500);
        hold.cancel();
        assertFalse(hold.holding());
        assertFalse(hold.expired(20_000));
    }
}
