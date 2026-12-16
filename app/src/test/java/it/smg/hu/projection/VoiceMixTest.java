package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoiceMixTest {

    private static final String SPEECH = "SpeechAudioOutput";
    private static final String SYSTEM = "SystemAudioOutput";

    private static byte[] pcm(short... samples) {
        final byte[] data = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            data[2 * i] = (byte) samples[i];
            data[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        return data;
    }

    private static byte[] constant(int frames, int channels, int value) {
        final short[] samples = new short[frames * channels];
        java.util.Arrays.fill(samples, (short) value);
        return pcm(samples);
    }

    private static int sample(byte[] data, int index) {
        return (short) ((data[2 * index] & 0xff) | (data[2 * index + 1] << 8));
    }

    /** 48 kHz stereo, ms long, all at value. */
    private static byte[] music(int ms, int value) {
        return constant(48 * ms, 2, value);
    }

    @Test
    public void aMonoVoiceReachesBothChannelsAtTheMusicsRate() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        mix.write(SPEECH, constant(16 * 100, 1, 1000), 0); // 100 ms
        final byte[] out = music(20, 0);
        assertTrue(mix.mixInto(out, out.length, 48000, 2, 1f));
        for (int i = 0; i < out.length / 2; i++) {
            assertEquals(1000, sample(out, i));
        }
    }

    @Test
    public void inBetweenSamplesAreInterpolated() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        final short[] ramp = new short[16 * 100];
        for (int i = 0; i < ramp.length; i++) {
            ramp[i] = (short) (i * 30);
        }
        mix.write(SPEECH, pcm(ramp), 0);
        final byte[] out = new byte[4 * 30]; // 30 frames, stereo
        mix.mixInto(out, out.length, 48000, 2, 1f);
        for (int frame = 0; frame < 30; frame++) {
            // Three output frames per input frame: 0, 10, 20, 30, ...
            assertEquals(frame * 10, sample(out, 2 * frame), 1);
            assertEquals(sample(out, 2 * frame), sample(out, 2 * frame + 1));
        }
    }

    @Test
    public void theSameFormatPassesThroughExactly() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SPEECH, 48000, 2, 0);
        final short[] samples = new short[48 * 2 * 100];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = (short) (i * 7 - 9000);
        }
        mix.write(SPEECH, pcm(samples), 0);
        final byte[] out = music(10, 0);
        mix.mixInto(out, out.length, 48000, 2, 1f);
        for (int i = 0; i < out.length / 2; i++) {
            assertEquals(samples[i], sample(out, i));
        }
    }

    @Test
    public void itWaitsForEnoughVoiceBeforeStarting() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        mix.write(SPEECH, constant(16 * (VoiceMix.START_MS - 20), 1, 500), 0);
        assertFalse(mix.ready());
        final byte[] out = music(20, 100);
        assertFalse(mix.mixInto(out, out.length, 48000, 2, 1f));
        assertEquals(100, sample(out, 0));
        mix.write(SPEECH, constant(16 * 20, 1, 500), 0);
        assertTrue(mix.ready());
        mix.mixInto(out, out.length, 48000, 2, 1f);
        assertEquals(600, sample(out, 0));
    }

    @Test
    public void aShortSoundStillGoesOutWhenItEnds() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SYSTEM, 16000, 1, 0);
        mix.write(SYSTEM, constant(16 * 30, 1, 700), 0); // a 30 ms click
        assertFalse(mix.ready());
        mix.voiceStopped(SYSTEM, 0);
        assertTrue(mix.ready());
        final byte[] out = music(100, 0);
        mix.mixInto(out, out.length, 48000, 2, 1f);
        assertEquals(700, sample(out, 0));
        assertEquals(0, sample(out, out.length / 2 - 1)); // 30 ms of 100
        assertFalse(mix.ready());
    }

    @Test
    public void theMusicIsLoweredAndTheSumNeverWraps() {
        final VoiceMix mix = new VoiceMix();
        byte[] out = music(10, 10000);
        assertTrue(mix.mixInto(out, out.length, 48000, 2, 0.3f));
        assertEquals(3000, sample(out, 0), 1);
        // Nothing to do at full gain and no voice.
        out = music(10, 10000);
        assertFalse(mix.mixInto(out, out.length, 48000, 2, 1f));
        assertEquals(10000, sample(out, 0));

        mix.voiceStarted(SPEECH, 48000, 1, 0);
        mix.write(SPEECH, constant(48 * 100, 1, 20000), 0);
        out = music(10, 30000);
        mix.mixInto(out, out.length, 48000, 2, 1f);
        assertEquals(Short.MAX_VALUE, sample(out, 0));
        mix.forget(SPEECH);
        mix.voiceStarted(SPEECH, 48000, 1, 0);
        mix.write(SPEECH, constant(48 * 100, 1, -20000), 0);
        out = music(10, -30000);
        mix.mixInto(out, out.length, 48000, 2, 1f);
        assertEquals(Short.MIN_VALUE, sample(out, 0));
    }

    @Test
    public void twoVoicesAddUp() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        mix.voiceStarted(SYSTEM, 16000, 1, 0);
        mix.write(SPEECH, constant(16 * 100, 1, 1000), 0);
        mix.write(SYSTEM, constant(16 * 100, 1, 250), 0);
        final byte[] out = music(10, 5);
        mix.mixInto(out, out.length, 48000, 2, 1f);
        assertEquals(1255, sample(out, 0));
    }

    @Test
    public void tooMuchWaitingDropsTheOldest() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        mix.write(SPEECH, constant(16 * VoiceMix.MAX_MS, 1, 111), 0);
        mix.write(SPEECH, constant(16 * 200, 1, 222), 0);
        // What is left: the newest MAX_MS, of which the last 200 ms are 222.
        final byte[] out = music(VoiceMix.MAX_MS - 200 - 10, 0);
        mix.mixInto(out, out.length, 48000, 2, 1f);
        assertEquals(111, sample(out, 0));
        final byte[] next = music(100, 0);
        mix.mixInto(next, next.length, 48000, 2, 1f);
        assertEquals(222, sample(next, next.length / 2 - 2));
    }

    @Test
    public void theTrackStaysOpenWhileAVoiceIsAround() {
        final VoiceMix mix = new VoiceMix();
        assertFalse(mix.active(10_000));
        mix.voiceStarted(SPEECH, 16000, 1, 10_000);
        assertTrue(mix.active(60_000)); // still on
        mix.write(SPEECH, constant(16 * 100, 1, 1), 60_000);
        mix.voiceStopped(SPEECH, 61_000);
        assertTrue(mix.active(70_000)); // still waiting to go out
        final byte[] out = music(200, 0);
        mix.mixInto(out, out.length, 48000, 2, 1f);
        assertTrue(mix.active(71_000 + VoiceMix.RELEASE_MS - 1 - 10_000)); // just after its end
        assertFalse(mix.active(61_000 + VoiceMix.RELEASE_MS));
    }

    @Test
    public void theVoiceOpensTheMusicsTrackWhenThereIsOne() {
        final VoiceMix mix = new VoiceMix();
        final int[] opened = {0};
        final VoiceMix.MusicTrack music = () -> opened[0]++;
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        assertEquals(0, opened[0]);
        assertFalse(mix.hasMusic());
        mix.attachMusic(music);
        assertTrue(mix.hasMusic());
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        assertEquals(1, opened[0]);
        mix.detachMusic(() -> { });
        assertTrue(mix.hasMusic()); // another track's detach changes nothing
        mix.detachMusic(music);
        assertFalse(mix.hasMusic());
    }

    @Test
    public void aGapInThePacketsLeavesSilenceNotGarbage() {
        final VoiceMix mix = new VoiceMix();
        mix.voiceStarted(SPEECH, 16000, 1, 0);
        mix.write(SPEECH, constant(16 * 100, 1, 900), 0);
        final byte[] first = music(150, 0); // more than there is
        mix.mixInto(first, first.length, 48000, 2, 1f);
        assertEquals(900, sample(first, 0));
        assertEquals(0, sample(first, first.length / 2 - 1));
        // The next packet goes on from where the voice stopped.
        mix.write(SPEECH, constant(16 * 100, 1, 400), 0);
        final byte[] second = music(20, 0);
        mix.mixInto(second, second.length, 48000, 2, 1f);
        assertEquals(400, sample(second, 4), 500);
    }
}
