package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class AudioStatsTest {

    private long now_ = 1000000L;

    @Before
    public void setUp() {
        AudioStats.resetForTest();
        AudioStats.setClockForTest(() -> now_);
    }

    @After
    public void tearDown() {
        AudioStats.setClockForTest(null);
        AudioStats.resetForTest();
    }

    // 16-bit little-endian PCM, every sample the same.
    private static byte[] pcm(int sample, int samples) {
        final byte[] data = new byte[samples * 2];
        for (int i = 0; i < samples; i++) {
            data[2 * i] = (byte) sample;
            data[2 * i + 1] = (byte) (sample >> 8);
        }
        return data;
    }

    // One packet every 100 ms for the given time.
    private void feed(String channel, int sample, long ms) {
        for (long t = 0; t < ms; t += 100) {
            AudioStats.onPacket(channel, pcm(sample, 960), false);
            now_ += 100;
        }
    }

    @Test
    public void nothingYet() {
        assertEquals("audio -", AudioStats.summary());
        assertEquals("out - (no sound channel opened yet)", AudioStats.report());
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 3);
        assertEquals("out speech 16000 Hz mono s3 | stopped | nothing received | starts 0", AudioStats.report());
        AudioStats.onStart("SpeechAudioOutput");
        assertEquals("audio waiting", AudioStats.summary());
    }

    @Test
    public void theVoiceLeadInShows() {
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 15);
        AudioStats.onPadding("SpeechAudioOutput", 600, 2500);
        AudioStats.onStart("SpeechAudioOutput");
        AudioStats.onStop("SpeechAudioOutput");
        AudioStats.onStart("SpeechAudioOutput");
        AudioStats.onResumed("SpeechAudioOutput");
        assertEquals("out speech 16000 Hz mono s15 | playing 0 s | nothing received | starts 2 | lead 600 ms, kept open x1",
                AudioStats.report());
        // Without padding the line is as before.
        AudioStats.configure("MediaAudioOutput", 48000, 2, 16, 11);
        AudioStats.onPadding("MediaAudioOutput", 0, 0);
        assertTrue(AudioStats.report().endsWith("out media 48000 Hz stereo s11 | stopped | nothing received | starts 0"));
    }

    // Samples of silence, then samples at the given level (16 kHz mono).
    private static byte[] voice(int silentSamples, int level, int loudSamples) {
        final byte[] data = new byte[(silentSamples + loudSamples) * 2];
        for (int i = silentSamples; i < silentSamples + loudSamples; i++) {
            final int sample = i % 2 == 0 ? level : -level;
            data[2 * i] = (byte) sample;
            data[2 * i + 1] = (byte) (sample >> 8);
        }
        return data;
    }

    private static String onsetLine() {
        final String report = AudioStats.report();
        final int at = report.indexOf("\nout-on ");
        return at < 0 ? "" : report.substring(at + 1).split("\n")[0];
    }

    @Test
    public void aVoiceThatArrivesWholeStartsWithSomeSilence() {
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 15);
        AudioStats.onStart("SpeechAudioOutput");
        assertEquals("", onsetLine());
        now_ += 41;
        // 60 ms of silence, then the voice at about -10 dB: said once the
        // 10 ms piece the voice begins in is complete.
        AudioStats.onPacket("SpeechAudioOutput", voice(960, 10000, 40), false);
        assertEquals("", onsetLine());
        AudioStats.onPacket("SpeechAudioOutput", voice(0, 10000, 120), false);
        assertEquals("out-on speech: new quiet 60 ms first -inf dB wait 41 ms", onsetLine());
        // The rest of the sound changes nothing.
        AudioStats.onPacket("SpeechAudioOutput", voice(0, 20000, 1000), false);
        assertEquals("out-on speech: new quiet 60 ms first -inf dB wait 41 ms", onsetLine());
    }

    @Test
    public void aVoiceAlreadyCutIsLoudFromItsFirstPiece() {
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 15);
        AudioStats.onStart("SpeechAudioOutput");
        now_ += 38;
        AudioStats.onPacket("SpeechAudioOutput", voice(0, 11627, 1000), false);
        assertEquals("out-on speech: new quiet 0 ms first -9 dB wait 38 ms", onsetLine());
    }

    @Test
    public void theSilenceMayRunOverSeveralPackets() {
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 15);
        AudioStats.onStart("SpeechAudioOutput");
        now_ += 20;
        // 1000 samples a packet (62.5 ms), as the box sends them: 2.5 packets of silence.
        AudioStats.onPacket("SpeechAudioOutput", voice(1000, 0, 0), false);
        assertEquals("", onsetLine());
        now_ += 62;
        AudioStats.onPacket("SpeechAudioOutput", voice(1000, 0, 0), false);
        now_ += 62;
        AudioStats.onPacket("SpeechAudioOutput", voice(500, 3000, 500), false);
        // 2500 samples = 156 ms: fifteen whole quiet pieces, the sixteenth has the sound.
        assertEquals("out-on speech: new quiet 150 ms first -inf dB wait 20 ms", onsetLine());
    }

    @Test
    public void aSoundThatStaysSilentIsNotedToo() {
        AudioStats.configure("SystemAudioOutput", 16000, 1, 16, 15);
        AudioStats.onStart("SystemAudioOutput");
        for (int i = 0; i < 8; i++) {
            now_ += 62;
            AudioStats.onPacket("SystemAudioOutput", voice(1000, 0, 0), false);
        }
        assertEquals("out-on system: new quiet 500+ ms first -inf dB wait 62 ms", onsetLine());
    }

    @Test
    public void aSoundOnAHeldTrackSaysSoAndTheLastThreeAreKept() {
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 15);
        for (int i = 1; i <= 4; i++) {
            AudioStats.onStart("SpeechAudioOutput");
            if (i > 1) {
                AudioStats.onResumed("SpeechAudioOutput");
            }
            now_ += 10 * i;
            AudioStats.onPacket("SpeechAudioOutput", voice(160 * i, 5000, 400), false);
            AudioStats.onStop("SpeechAudioOutput");
        }
        assertEquals("out-on speech: held quiet 40 ms first -inf dB wait 40 ms"
                + " | held quiet 30 ms first -inf dB wait 30 ms"
                + " | held quiet 20 ms first -inf dB wait 20 ms", onsetLine());
    }

    @Test
    public void quietNoiseBelowTheThresholdIsNotTheVoice() {
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 15);
        AudioStats.onStart("SpeechAudioOutput");
        now_ += 5;
        // 100 ms of hiss at -60 dB, then speech.
        final byte[] hiss = voice(0, 33, 1600);
        final byte[] speech = voice(0, 8000, 400);
        final byte[] both = new byte[hiss.length + speech.length];
        System.arraycopy(hiss, 0, both, 0, hiss.length);
        System.arraycopy(speech, 0, both, hiss.length, speech.length);
        AudioStats.onPacket("SpeechAudioOutput", both, false);
        assertEquals("out-on speech: new quiet 100 ms first -60 dB wait 5 ms", onsetLine());
    }

    @Test
    public void theMusicHasNoOnsetLineAndStereoIsMeasuredByFrames() {
        AudioStats.configure("MediaAudioOutput", 48000, 2, 16, 11);
        AudioStats.onStart("MediaAudioOutput");
        AudioStats.onPacket("MediaAudioOutput", pcm(9000, 4800), false);
        assertEquals("", onsetLine());

        // A stereo voice channel: 480 frames (960 samples) are 10 ms.
        AudioStats.configure("SpeechAudioOutput", 48000, 2, 16, 15);
        AudioStats.onStart("SpeechAudioOutput");
        final byte[] data = new byte[4 * 480 * 3];
        // Sound on the right channel only, from the third 10 ms piece.
        for (int frame = 960; frame < 1440; frame++) {
            data[4 * frame + 2] = (byte) 4000;
            data[4 * frame + 3] = (byte) (4000 >> 8);
        }
        AudioStats.onPacket("SpeechAudioOutput", data, false);
        assertEquals("out-on speech: new quiet 20 ms first -inf dB wait 0 ms", onsetLine());
    }

    @Test
    public void theVoiceRouteShows() {
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 15);
        AudioStats.onStreamType("SpeechAudioOutput", 11);
        AudioStats.onVoiceRoute("SpeechAudioOutput", true);
        AudioStats.onVoiceRoute("SpeechAudioOutput", true);
        AudioStats.onVoiceRoute("SpeechAudioOutput", false);
        assertEquals("out speech 16000 Hz mono s11 | stopped | nothing received | starts 0 | all speakers x2, navi x1",
                AudioStats.report());
        AudioStats.onFallback("SpeechAudioOutput", "s11 state 0");
        assertEquals("out speech 16000 Hz mono s11 | stopped | nothing received | starts 0 | all speakers x2, navi x1"
                + " | fallback x1 (s11 state 0)", AudioStats.report());
        // A fallback that worked is no error for the status pill.
        AudioStats.onStart("SpeechAudioOutput");
        assertEquals("audio waiting", AudioStats.summary());
    }

    /** The measure before the integer loop, as the reference. */
    private static double[] reference(java.util.List<byte[]> packets) {
        int peak = 0;
        double sum = 0;
        long samples = 0;
        for (byte[] data : packets) {
            for (int i = 0; i + 1 < data.length; i += 2) {
                final int sample = (short) ((data[i] & 0xff) | (data[i + 1] << 8));
                peak = Math.max(peak, Math.abs(sample));
                sum += (double) sample * sample;
                samples++;
            }
        }
        return new double[] {peak, Math.sqrt(sum / samples)};
    }

    @Test
    public void theLevelsAreExactlyTheSamplesOnes() {
        final java.util.Random random = new java.util.Random(7);
        for (int round = 0; round < 50; round++) {
            AudioStats.resetForTest();
            final java.util.List<byte[]> packets = new java.util.ArrayList<>();
            final long start = now_;
            // Packets inside one window, odd lengths and the extremes included.
            for (int p = 0; p < 12; p++) {
                now_ = start + 50L * p;
                final byte[] data = new byte[1 + random.nextInt(4100)];
                random.nextBytes(data);
                if (p == 3 && data.length >= 4) {
                    data[0] = 0x00; data[1] = (byte) 0x80; // -32768
                    data[2] = (byte) 0xff; data[3] = 0x7f; // 32767
                }
                packets.add(data);
                final int peak = AudioStats.onPacket("MediaAudioOutput", data, false);
                assertEquals((int) reference(java.util.Collections.singletonList(data))[0], peak);
            }
            // The window closes on the packet that reaches its length, measured with it.
            now_ = start + AudioStats.LEVEL_WINDOW_MS;
            final byte[] closing = new byte[2 + 2 * random.nextInt(500)];
            random.nextBytes(closing);
            packets.add(closing);
            AudioStats.onPacket("MediaAudioOutput", closing, false);
            final double[] expected = reference(packets);
            final double[] level = AudioStats.levelForTest("MediaAudioOutput");
            assertEquals(expected[0], level[0], 0);
            assertEquals(expected[1], level[1], expected[1] * 1e-12);
            now_ += 5000;
        }
    }

    @Test
    public void aPacketGivesItsPeak() {
        assertEquals(1200, AudioStats.onPacket("SpeechAudioOutput", pcm(-1200, 160), false));
        assertEquals(0, AudioStats.onPacket("SpeechAudioOutput", new byte[0], false));
    }

    @Test
    public void soundArrives() {
        AudioStats.configure("MediaAudioOutput", 48000, 2, 16, 3);
        AudioStats.onStart("MediaAudioOutput");
        feed("MediaAudioOutput", -3277, 1500);
        assertEquals("audio media -20 dB", AudioStats.summary());
        final String report = AudioStats.report();
        assertTrue(report, report.startsWith("out media 48000 Hz stereo s3 | playing 1 s | 28 KB 15 pkt, last 0.1 s"
                + " | peak -20 dB rms -20 dB | starts 1"));
    }

    @Test
    public void silenceAndThenNothing() {
        AudioStats.configure("MediaAudioOutput", 48000, 2, 16, 3);
        AudioStats.onStart("MediaAudioOutput");
        feed("MediaAudioOutput", 0, 1500);
        assertEquals("audio silent", AudioStats.summary());
        assertTrue(AudioStats.report(), AudioStats.report().contains("| peak -inf dB rms -inf dB |"));
        now_ += AudioStats.RECENT_MS + 1;
        assertEquals("audio waiting", AudioStats.summary());
        AudioStats.onStop("MediaAudioOutput");
        assertEquals("audio -", AudioStats.summary());
    }

    @Test
    public void trackFailures() {
        AudioStats.configure("MediaAudioOutput", 48000, 2, 16, 3);
        AudioStats.onStart("MediaAudioOutput");
        AudioStats.onTrackFailed("MediaAudioOutput", "state 0");
        assertEquals("audio err", AudioStats.summary());
        assertTrue(AudioStats.report(), AudioStats.report().endsWith("| ERR track x1 write x0 (state 0)"));
        // A new start clears the flag for the pill, the count stays in the report.
        AudioStats.onStop("MediaAudioOutput");
        AudioStats.onStart("MediaAudioOutput");
        assertEquals("audio waiting", AudioStats.summary());
        AudioStats.onWriteError("MediaAudioOutput", -3);
        assertTrue(AudioStats.report(), AudioStats.report().endsWith("| ERR track x1 write x1 (write -3)"));
    }

    @Test
    public void loudestRecentChannelWins() {
        AudioStats.configure("MediaAudioOutput", 48000, 2, 16, 3);
        AudioStats.configure("SpeechAudioOutput", 16000, 1, 16, 3);
        feed("MediaAudioOutput", 328, 1200);
        feed("SpeechAudioOutput", 16384, 1200);
        assertEquals("audio speech -6 dB", AudioStats.summary());
        AudioStats.onPacket("SpeechAudioOutput", pcm(1, 10), true);
        assertTrue(AudioStats.report(), AudioStats.report().contains("| drops 1"));
    }

    @Test
    public void names() {
        assertEquals("media", AudioStats.shortName("MediaAudioOutput"));
        assertEquals("system", AudioStats.shortName("SystemAudioOutput"));
        assertEquals("other", AudioStats.shortName("Other"));
    }

    @Test public void musicPacketsCanBeSilentForElevenSeconds() {
        String channel = "MediaAudioOutput";
        AudioStats.configure(channel, 48000, 2, 16, 11);
        AudioStats.onStart(channel);
        final byte[] silence = pcm(0, 9600);
        for (int n = 0; n < 110; n++) {
            AudioStats.onPacket(channel, silence, false);
            now_ += 100;
        }
        assertTrue(AudioStats.report().contains("first packet 0 ms, signal -"));
        AudioStats.onPacket(channel, pcm(-2000, 960), false);
        now_ += 150;
        AudioStats.onPacket(channel, pcm(9000, 960), false);
        assertTrue(AudioStats.report().contains("first packet 0 ms, signal 11000 ms"));
    }

    @Test public void lateFirstPacketIsDistinctFromSilentPackets() {
        String channel = "MediaAudioOutput";
        AudioStats.configure(channel, 48000, 2, 16, 11);
        AudioStats.onStart(channel);
        now_ += 11000;
        AudioStats.onPacket(channel, pcm(2000, 960), false);
        assertTrue(AudioStats.report().contains("first packet 11000 ms, signal 11000 ms"));
    }

    @Test public void delayedSystemGuidanceIsIndependentOfSpeechAndResets() {
        String system = "SystemAudioOutput";
        String speech = "SpeechAudioOutput";
        AudioStats.configure(system, 16000, 1, 16, 15);
        AudioStats.configure(speech, 16000, 1, 16, 15);
        AudioStats.onStart(system);
        AudioStats.onStart(speech);
        now_ += 20;
        AudioStats.onPacket(system, pcm(327, 8000), false);
        AudioStats.onPacket(speech, pcm(328, 160), false);
        now_ += 620;
        AudioStats.onPacket(system, pcm(-328, 160), false);
        String report = AudioStats.report();
        assertTrue(report.contains("first packet 20 ms, signal 20 ms"));
        assertTrue(report.contains("first packet 20 ms, signal 640 ms"));
        AudioStats.onStop(system);
        AudioStats.onStart(system);
        assertTrue(!AudioStats.report().contains("signal 640 ms"));
        now_ += 70;
        AudioStats.onPacket(system, pcm(-400, 160), false);
        assertTrue(AudioStats.report().contains("first packet 70 ms, signal 70 ms"));
    }

    @Test public void stoppedChannelNeverAttributesLateSoundToOldStart() {
        String channel = "SystemAudioOutput";
        AudioStats.configure(channel, 16000, 1, 16, 15);
        AudioStats.onStart(channel);
        AudioStats.onStop(channel);
        now_ += 400;
        AudioStats.onPacket(channel, pcm(2000, 160), false);
        assertTrue(!AudioStats.report().contains("first packet"));
    }
}
