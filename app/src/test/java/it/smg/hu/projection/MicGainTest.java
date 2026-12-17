package it.smg.hu.projection;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MicGainTest {

    private static byte[] samples(int... values) {
        final byte[] pcm = new byte[values.length * 2];
        for (int i = 0; i < values.length; i++) {
            pcm[i * 2] = (byte) values[i];
            pcm[i * 2 + 1] = (byte) (values[i] >> 8);
        }
        return pcm;
    }

    private static int sample(byte[] pcm, int index) {
        return (short) ((pcm[index * 2] & 0xff) | (pcm[index * 2 + 1] << 8));
    }

    @Test
    public void zeroDecibelsLeavesTheSoundAlone() {
        final byte[] pcm = samples(1, -1, 1234, -32768, 32767);
        final byte[] before = pcm.clone();
        MicGain.apply(pcm, pcm.length, 0);
        assertArrayEquals(before, pcm);
    }

    @Test
    public void sixDecibelsDoublesAndTwelveQuadruples() {
        final byte[] pcm = samples(100, -100, 1000, -1000);
        MicGain.apply(pcm, pcm.length, 6);
        // 10^(6/20) = 1.995
        assertEquals(199, sample(pcm, 0));
        assertEquals(-200, sample(pcm, 1));
        assertEquals(1995, sample(pcm, 2));
        assertEquals(-1996, sample(pcm, 3));

        final byte[] more = samples(100, -100);
        MicGain.apply(more, more.length, 12);
        assertEquals(398, sample(more, 0));
        assertEquals(-399, sample(more, 1));
    }

    @Test
    public void whatWouldOverflowStaysAtTheLimit() {
        final byte[] pcm = samples(20000, -20000, 32767, -32768);
        MicGain.apply(pcm, pcm.length, 18);
        assertEquals(32767, sample(pcm, 0));
        assertEquals(-32768, sample(pcm, 1));
        assertEquals(32767, sample(pcm, 2));
        assertEquals(-32768, sample(pcm, 3));
    }

    @Test
    public void onlyWholeSamplesWithinTheLengthAreTouched() {
        final byte[] pcm = samples(100, 100, 100);
        MicGain.apply(pcm, 3, 6);
        assertEquals(199, sample(pcm, 0));
        assertEquals(100, sample(pcm, 1));
        assertEquals(100, sample(pcm, 2));
        // Nothing to do with nothing.
        MicGain.apply(null, 10, 6);
        MicGain.apply(pcm, 0, 6);
        assertEquals(199, sample(pcm, 0));
    }

    @Test
    public void theGainsGoRoundAndAStrangeValueIsBroughtToTheNearest() {
        assertEquals(6, MicGain.next(0));
        assertEquals(12, MicGain.next(6));
        assertEquals(18, MicGain.next(12));
        assertEquals(24, MicGain.next(18));
        assertEquals(0, MicGain.next(24));
        assertEquals(6, MicGain.valid(7));
        assertEquals(0, MicGain.valid(-5));
        assertEquals(24, MicGain.valid(40));
        assertEquals(12, MicGain.next(5));
    }

    @Test
    public void theGainSuggestedBringsTheVoiceToItsPlaceWithoutClipping() {
        assertEquals(24, MicGain.max());
        // The car's microphone on 6 December: -39 dB with no gain. 27 dB short: 24.
        assertEquals(24, MicGain.suggest(-39, 0));
        // -20 dB: 8 short, and 6 is the most that does not pass the target.
        assertEquals(6, MicGain.suggest(-20, 0));
        // Already there, or a little under: nothing to change.
        assertEquals(0, MicGain.suggest(-12, 0));
        assertEquals(0, MicGain.suggest(-15, 0));
        assertEquals(12, MicGain.suggest(-14, 12));
        // Measured with a gain on: what is suggested counts from no gain.
        assertEquals(18, MicGain.suggest(-27, 6));
        // Too loud with 24: down.
        assertEquals(12, MicGain.suggest(0, 24));
        assertEquals(0, MicGain.suggest(0, 6));
        // Loud without any gain: nothing lower to offer.
        assertEquals(0, MicGain.suggest(-1, 0));
    }

    @Test
    public void theLargestGainOnTheLargestSampleDoesNotWrapAround() {
        final byte[] pcm = samples(32767, -32768, 2000, -2000);
        MicGain.apply(pcm, pcm.length, 24);
        assertEquals(32767, sample(pcm, 0));
        assertEquals(-32768, sample(pcm, 1));
        // 10^(24/20) = 15.849
        assertEquals(31697, sample(pcm, 2));
        assertEquals(-31698, sample(pcm, 3));
    }
}
