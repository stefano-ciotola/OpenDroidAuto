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
}
