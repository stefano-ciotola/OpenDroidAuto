package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class MicStatsTest {

    private long now_;

    @Before
    public void setUp() {
        MicStats.resetForTest();
        now_ = 1_000_000L;
        MicStats.setClockForTest(() -> now_);
        MicStats.configure(0, 16000, 1, 16);
    }

    @After
    public void tearDown() {
        MicStats.setClockForTest(null);
        MicStats.resetForTest();
    }

    // 100 ms of 16 kHz mono samples at the given amplitude, as the native side hands them.
    private static ByteBuffer chunk(int amplitude) {
        final int samples = 1600;
        final ByteBuffer buffer = ByteBuffer.allocateDirect(samples * 2).order(ByteOrder.nativeOrder());
        for (int i = 0; i < samples; i++) {
            buffer.putShort(i * 2, (short) (i % 2 == 0 ? amplitude : -amplitude));
        }
        return buffer;
    }

    private void feed(int amplitude, long ms) {
        for (long t = 0; t < ms; t += 100) {
            now_ += 100;
            final ByteBuffer buffer = chunk(amplitude);
            MicStats.onRead(buffer, buffer.capacity(), true);
        }
    }

    @Test
    public void aReadMeasuresEverySampleAndLeavesTheBufferAlone() {
        final java.util.Random random = new java.util.Random(11);
        for (ByteOrder order : new ByteOrder[] {ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
            MicStats.resetForTest();
            MicStats.configure(0, 16000, 1, 16);
            MicStats.onOpened();
            int peak = 0;
            double sum = 0;
            long samples = 0;
            final long start = now_;
            for (int read = 0; read < 11; read++) {
                // Ten inside one window, the eleventh closes it (measured with it).
                now_ = read < 10 ? start + 50L * read : start + MicStats.LEVEL_WINDOW_MS;
                final ByteBuffer buffer = ByteBuffer.allocateDirect(2048).order(order);
                for (int i = 0; i < 1024; i++) {
                    final int sample = read == 4 && i == 0 ? -32768 : read == 4 && i == 1 ? 32767
                            : random.nextInt(65536) - 32768;
                    buffer.putShort(i * 2, (short) sample);
                }
                buffer.position(5).limit(1999); // as the native side may leave it
                final int length = 2000 - 2 * random.nextInt(100) - (read % 2); // odd sometimes
                for (int i = 0; i + 1 < (Math.min(length, 2048) & ~1); i += 2) {
                    final int sample = buffer.getShort(i);
                    peak = Math.max(peak, Math.abs(sample));
                    sum += (double) sample * sample;
                    samples++;
                }
                MicStats.onRead(buffer, length, true);
                assertEquals(5, buffer.position());
                assertEquals(1999, buffer.limit());
                assertEquals(order, buffer.order());
            }
            final double[] level = MicStats.levelForTest();
            assertEquals(peak, level[0], 0);
            final double rms = Math.sqrt(sum / samples);
            assertEquals(rms, level[1], rms * 1e-12);
        }
    }

    @Test
    public void neverOpened() {
        assertEquals("mic -", MicStats.summary());
        final String report = MicStats.report();
        assertTrue(report, report.startsWith("mic never opened | opened x0 | DEFAULT 16000 Hz mono"));
        assertTrue(report, report.endsWith("\nmic-evt -"));
    }

    @Test
    public void openShowsLevelAndData() {
        MicStats.onOpened();
        feed(16384, 1500); // half scale: -6 dB
        final String report = MicStats.report();
        assertTrue(report, report.startsWith("mic open 1 s | peak -6 dB rms -6 dB | 46 KB | err 0 | opened x1"));
        assertEquals("mic open -6 dB", MicStats.summary());
    }

    @Test
    public void silenceIsFlaggedAfterTwoSeconds() {
        MicStats.onOpened();
        feed(0, 1500);
        assertFalse(MicStats.report().contains("SILENT"));
        feed(0, 2000);
        assertTrue(MicStats.report(), MicStats.report().contains("| peak -inf dB rms -inf dB | SILENT 3 s |"));
        assertEquals("mic SILENT", MicStats.summary());
        feed(3277, 1200); // speech: -20 dB, the warning goes
        assertFalse(MicStats.report(), MicStats.report().contains("SILENT"));
        assertEquals("mic open -20 dB", MicStats.summary());
    }

    @Test
    public void closeLeavesAnEvent() {
        MicStats.onOpened();
        feed(3277, 3000);
        MicStats.onClosed();
        assertEquals("mic closed", MicStats.summary());
        final String report = MicStats.report();
        assertTrue(report, report.startsWith("mic closed | opened x1 |"));
        assertTrue(report, report.contains("\nmic-evt close "));
        assertTrue(report, report.contains(" (3 s, peak -20 dB) | open "));
        // Reads after closing are not counted.
        MicStats.onOpened();
        MicStats.onClosed();
        feed(32767, 500);
        assertEquals("mic closed", MicStats.summary());
    }

    @Test
    public void failuresAndErrorsAreCounted() {
        MicStats.onOpenFailed("init");
        assertEquals("mic failed", MicStats.summary());
        assertTrue(MicStats.report(), MicStats.report().contains("| opened x0 failed x1 |"));
        assertTrue(MicStats.report(), MicStats.report().contains("mic-evt open failed (init) "));
        MicStats.onReadError(); // closed: not counted
        MicStats.onOpened();
        MicStats.onReadError();
        MicStats.onReadError();
        assertTrue(MicStats.report(), MicStats.report().contains("| err 2 |"));
        MicStats.onClosed();
        assertEquals("mic closed", MicStats.summary());
    }

    @Test
    public void anOpeningThatTookMoreThanOneTrySaysSo() {
        MicStats.onOpened("freed a stuck recording, 3rd try");
        assertTrue(MicStats.report(), MicStats.report().contains("mic-evt open " + MicStats.time(now_)
                + " (freed a stuck recording, 3rd try)"));
        assertTrue(MicStats.summary(), MicStats.summary().startsWith("mic open"));
    }

    @Test
    public void theLineSaysHowLongTheOpeningTookAndWhenThePhoneWasAnswered() {
        MicStats.configure(6, 16000, 1, 16);
        assertFalse(MicStats.report().contains("answer"));

        MicStats.onOpened();
        MicStats.onAnswer(false, 230);
        assertTrue(MicStats.report(), MicStats.report().contains(" | answer after 230 ms"));

        MicStats.onClosed();
        MicStats.onOpened();
        MicStats.onAnswer(true, 180);
        final String report = MicStats.report();
        assertTrue(report, report.contains(" | answer first, open 180 ms"));
        assertFalse(report, report.contains("answer after"));
    }

    @Test
    public void aMicrophoneStuckInTheHeadUnitIsSaidUntilItOpensAgain() {
        MicStats.onOpenFailed("STUCK in the Honda's sound server", true);
        assertEquals("mic BLOCKED", MicStats.summary());
        assertTrue(MicStats.report(), MicStats.report().startsWith(
                "mic BLOCKED: restart the head unit | opened x0 failed x1"));
        assertTrue(MicStats.report(), MicStats.report().contains(
                "mic-evt open failed (STUCK in the Honda's sound server) " + MicStats.time(now_)));

        // A refusal after it is a plain failure again...
        MicStats.onOpenFailed("state 1 x3, release x1");
        assertEquals("mic failed", MicStats.summary());
        // ...and an opening clears it all.
        MicStats.onOpenFailed("stuck", true);
        MicStats.onOpened();
        assertTrue(MicStats.summary(), MicStats.summary().startsWith("mic open"));
        MicStats.onClosed();
        assertEquals("mic closed", MicStats.summary());
    }

    @Test
    public void keepsTheLastFourEventsNewestFirst() {
        for (int i = 0; i < 3; i++) {
            MicStats.onOpened();
            now_ += 1000;
            MicStats.onClosed();
        }
        final String events = MicStats.report().split("\n")[1];
        assertEquals(4, events.split(" \\| ").length);
        assertTrue(events, events.startsWith("mic-evt close "));
    }

    @Test
    public void decibelsAndSources() {
        assertEquals("0 dB", MicStats.decibels(32767));
        assertEquals("-20 dB", MicStats.decibels(3277));
        assertEquals("-inf dB", MicStats.decibels(0));
        assertEquals("VOICE_RECOGNITION", MicStats.sourceName(6));
        assertEquals("source 42", MicStats.sourceName(42));
    }
}
