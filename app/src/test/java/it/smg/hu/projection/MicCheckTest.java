package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MicCheckTest {

    private static byte[] samples(int... values) {
        final byte[] pcm = new byte[values.length * 2];
        for (int i = 0; i < values.length; i++) {
            pcm[i * 2] = (byte) values[i];
            pcm[i * 2 + 1] = (byte) (values[i] >> 8);
        }
        return pcm;
    }

    @Test
    public void theLevelIsTheLoudestSampleAndTheRootMeanSquare() {
        final byte[] pcm = samples(3000, -4000, 0, 0);
        final double[] level = MicCheck.level(pcm, pcm.length);
        assertEquals(4000, level[0], 0);
        // sqrt((9e6 + 16e6) / 4) = 2500
        assertEquals(2500, level[1], 0.001);
        // The most negative sample has no positive twin: it counts as full scale.
        assertEquals(32767, MicCheck.level(samples(-32768), 2)[0], 0);
    }

    @Test
    public void onlyWholeSamplesWithinTheLengthAreMeasured() {
        final byte[] pcm = samples(100, 20000);
        assertEquals(100, MicCheck.level(pcm, 3)[0], 0);
        assertEquals(100, MicCheck.level(pcm, 2)[0], 0);
        assertEquals(20000, MicCheck.level(pcm, 99)[0], 0);
        final double[] nothing = MicCheck.level(new byte[0], 0);
        assertEquals(0, nothing[0], 0);
        assertEquals(0, nothing[1], 0);
    }

    @Test
    public void decibelsAreBelowFullScale() {
        assertEquals(0, MicCheck.decibels(32768));
        assertEquals(-6, MicCheck.decibels(16384));
        assertEquals(-20, MicCheck.decibels(3276.8));
        // The levels the car's microphone has shown (statistics of 6 and 17 December).
        assertEquals(-39, MicCheck.decibels(368));
        assertEquals(-66, MicCheck.decibels(MicCheck.SILENT_PEAK));
        assertEquals(-99, MicCheck.decibels(0));
    }

    @Test
    public void aRecordingOfNothingIsSilentAndOneNeverMadeIsNot() {
        final MicCheck.Result silence = new MicCheck.Result(true, "", 3, 1.2, "off", 0, 4000);
        assertTrue(silence.silent());
        assertEquals("SILENT, 4.0 s, vr off, gain 0 dB", silence.describe());

        final MicCheck.Result voice = new MicCheck.Result(true, "", 6500, 900, "ecnc ok", 12, 3960);
        assertFalse(voice.silent());
        assertEquals(-14, voice.peakDb());
        assertEquals(-31, voice.rmsDb());
        assertEquals("peak -14 dB rms -31 dB, 3.9 s, vr ecnc ok, gain 12 dB", voice.describe());

        final MicCheck.Result refused = new MicCheck.Result(false, "mic BLOCKED", 0, 0, "", 0, 0);
        assertFalse(refused.silent());
        assertEquals("not opened: mic BLOCKED", refused.describe());
    }

    @Test
    public void beforeAnyTestTheResultsFileSaysSo() {
        // Nothing has run in this process: the tests never open a microphone.
        if (MicCheck.last() == null) {
            assertEquals("mic test: none", MicCheck.lastRun());
        }
        assertFalse(MicCheck.busy());
    }
}
