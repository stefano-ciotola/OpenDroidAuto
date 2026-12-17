package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoiceVolumeTest {

    private static byte[] pcm(int... samples) {
        final byte[] data = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            data[2 * i] = (byte) samples[i];
            data[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        return data;
    }

    private static int sample(byte[] data, int index) {
        return (short) ((data[2 * index] & 0xff) | (data[2 * index + 1] << 8));
    }

    @Test
    public void theGainFollowsTheSettingWithinItsRange() {
        final VoiceVolume volume = new VoiceVolume();
        volume.setGainDb(0);
        assertEquals(1f, volume.gain(), 1e-6);
        volume.setGainDb(6);
        assertEquals(1.995f, volume.gain(), 0.01);
        volume.setGainDb(40);
        assertEquals(VoiceVolume.MAX_DB, volume.gainDb());
        volume.setGainDb(-40);
        assertEquals(VoiceVolume.MIN_DB, volume.gainDb());
    }

    @Test
    public void theKeysMoveTheVoiceOnlyWhileItIsHeardOrJustAfter() {
        final int step = VoiceVolume.STEP_DB;
        final VoiceVolume volume = new VoiceVolume();
        volume.setGainDb(0);
        assertNull(volume.onVolumeKey(true, 1_000));
        volume.voiceHeard(2_000);
        assertEquals(Integer.valueOf(step), volume.onVolumeKey(true, 2_500));
        assertEquals(Integer.valueOf(2 * step), volume.onVolumeKey(true, 2_600));
        volume.voiceHeard(3_000);
        assertEquals(Integer.valueOf(step), volume.onVolumeKey(false, 3_000 + VoiceVolume.KEY_WINDOW_MS - 1));
        // Each press keeps the window open a little longer.
        assertEquals(Integer.valueOf(0), volume.onVolumeKey(false, 3_000 + 2 * VoiceVolume.KEY_WINDOW_MS - 2));
        assertNull(volume.onVolumeKey(false, 3_000 + 3 * VoiceVolume.KEY_WINDOW_MS));
    }

    @Test
    public void onePressIsOneDecibel() {
        // 3 dB a press was too coarse in the car.
        assertEquals(1, VoiceVolume.STEP_DB);
        final VoiceVolume volume = new VoiceVolume();
        volume.setGainDb(0);
        volume.voiceHeard(0);
        int db = 0;
        for (int press = 0; press < 30; press++) {
            db = volume.onVolumeKey(true, 1);
        }
        assertEquals(VoiceVolume.MAX_DB, db);
    }

    @Test
    public void silenceDoesNotKeepTheKeys() {
        // A channel the phone leaves started: without audible packets the
        // keys go back to the head unit after the window.
        final VoiceVolume volume = new VoiceVolume();
        volume.voiceHeard(10_000);
        assertNull(volume.onVolumeKey(true, 10_000 + VoiceVolume.KEY_WINDOW_MS));
        assertNull(volume.onVolumeKey(true, 60_000));
    }

    @Test
    public void theKeysStopAtTheEnds() {
        final VoiceVolume volume = new VoiceVolume();
        volume.setGainDb(VoiceVolume.MAX_DB);
        volume.voiceHeard(0);
        assertEquals(Integer.valueOf(VoiceVolume.MAX_DB), volume.onVolumeKey(true, 1));
        volume.setGainDb(VoiceVolume.MIN_DB);
        assertEquals(Integer.valueOf(VoiceVolume.MIN_DB), volume.onVolumeKey(false, 2));
    }

    @Test
    public void unityLeavesTheSamplesAlone() {
        final byte[] data = pcm(32767, -32768, 25000, -1, 0);
        final byte[] copy = data.clone();
        VoiceVolume.apply(data, data.length, 1f);
        assertEquals(java.util.Arrays.toString(copy), java.util.Arrays.toString(data));
    }

    @Test
    public void lowerIsExactAndLouderNeverClips() {
        byte[] data = pcm(20000, -20000, 7);
        VoiceVolume.apply(data, data.length, 0.5f);
        assertEquals(10000, sample(data, 0));
        assertEquals(-10000, sample(data, 1));
        assertEquals(3, sample(data, 2));

        data = pcm(32767, -32768, 30000, 1000);
        VoiceVolume.apply(data, data.length, 3.98f); // +12 dB
        assertTrue(sample(data, 0) <= Short.MAX_VALUE && sample(data, 0) > VoiceVolume.KNEE);
        assertTrue(sample(data, 1) >= -Short.MAX_VALUE && sample(data, 1) < -VoiceVolume.KNEE);
        assertTrue(sample(data, 2) < sample(data, 0) || sample(data, 2) == sample(data, 0));
        assertEquals(3980, sample(data, 3), 2);
    }

    @Test
    public void theLimiterIsSmoothAndRising() {
        int previous = VoiceVolume.limit(0);
        for (int x = 1; x < 4 * 32768; x += 37) {
            final int y = VoiceVolume.limit(x);
            assertTrue(y >= previous);
            assertTrue(y <= Short.MAX_VALUE);
            assertEquals(-y, VoiceVolume.limit(-x));
            previous = y;
        }
        assertEquals(VoiceVolume.KNEE, VoiceVolume.limit(VoiceVolume.KNEE));
        assertEquals(VoiceVolume.KNEE, VoiceVolume.limit(VoiceVolume.KNEE + 1), 1);
    }
}
