package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VoiceDuckingTest {

    private static final float EPS = 0.0001f;
    private static final float LOW = VoiceDucking.DUCKED_GAIN;

    @Test
    public void fastVoiceGateMatchesTheOriginalPeakForEveryPcm16Value() {
        byte[] packet = new byte[5];
        packet[4] = 127; // incomplete sample
        for (int value = Short.MIN_VALUE; value <= Short.MAX_VALUE; value++) {
            packet[2] = (byte) value;
            packet[3] = (byte) (value >> 8);
            assertEquals(Math.abs(value) >= VoiceDucking.AUDIBLE_PEAK, VoiceDucking.audible(packet));
        }
    }

    @Test
    public void theMusicIsLowWhileAVoiceSpeaks() {
        final VoiceDucking ducking = new VoiceDucking();
        assertEquals(1f, ducking.gain(1_000), EPS);
        ducking.voiceStarted(2_000);
        assertEquals(LOW, ducking.gain(2_000), EPS);
        ducking.voiceHeard(3_000);
        ducking.voiceHeard(4_900);
        ducking.voiceStopped(5_000);
        // Still low for a moment, so two prompts in a row do not make it jump.
        assertEquals(LOW, ducking.gain(5_000 + VoiceDucking.RELEASE_MS - 1), EPS);
        assertEquals(1f, ducking.gain(5_000 + VoiceDucking.RELEASE_MS), EPS);
    }

    @Test
    public void aVoiceLeftOpenOnSilenceGivesTheMusicBack() {
        final VoiceDucking ducking = new VoiceDucking();
        ducking.voiceStarted(1_000);
        ducking.voiceHeard(2_000);
        assertEquals(LOW, ducking.gain(2_000 + VoiceDucking.QUIET_MS - 1), EPS);
        assertEquals(1f, ducking.gain(2_000 + VoiceDucking.QUIET_MS), EPS);
        // It speaks again: down again.
        ducking.voiceHeard(9_000);
        assertEquals(LOW, ducking.gain(9_010), EPS);
        // Stopped long after its last word: no dip at the end.
        ducking.voiceStopped(20_000);
        assertEquals(1f, ducking.gain(20_001), EPS);
    }

    @Test
    public void speechAndSystemTogether() {
        final VoiceDucking ducking = new VoiceDucking();
        ducking.voiceStarted(1_000);
        ducking.voiceStarted(1_500);
        ducking.voiceStopped(2_000);
        assertEquals(LOW, ducking.gain(2_100), EPS);
        ducking.voiceStopped(2_200);
        assertEquals(LOW, ducking.gain(2_300), EPS);
        assertEquals(1f, ducking.gain(2_200 + VoiceDucking.RELEASE_MS), EPS);
    }

    @Test
    public void aStrayStopChangesNothing() {
        final VoiceDucking ducking = new VoiceDucking();
        ducking.voiceStopped(1_000);
        assertEquals(1f, ducking.gain(1_100), EPS);
        ducking.voiceStarted(2_000);
        ducking.voiceStopped(2_100);
        ducking.voiceStopped(2_200);
        assertEquals(1f, ducking.gain(2_100 + VoiceDucking.RELEASE_MS), EPS);
    }

    @Test
    public void theGainMovesInStepsNotJumps() {
        float gain = 1f;
        gain = VoiceDucking.ramp(gain, LOW, 20);
        assertEquals(0.9f, gain, EPS);
        gain = VoiceDucking.ramp(gain, LOW, 1_000);
        assertEquals(LOW, gain, EPS);
        gain = VoiceDucking.ramp(gain, 1f, 50);
        assertEquals(0.4f, gain, EPS);
        assertEquals(0.4f, VoiceDucking.ramp(gain, 1f, -5), EPS);
        assertEquals(1f, VoiceDucking.ramp(1f, 1f, 100), EPS);
    }
}
