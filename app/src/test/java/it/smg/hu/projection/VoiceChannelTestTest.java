package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoiceChannelTestTest {

    private static int sample(byte[] data, int index) {
        return (short) ((data[2 * index] & 0xff) | (data[2 * index + 1] << 8));
    }

    private static int peak(byte[] data, int fromMs, int toMs) {
        int peak = 0;
        for (int i = fromMs * 16; i < toMs * 16; i++) {
            peak = Math.max(peak, Math.abs(sample(data, i)));
        }
        return peak;
    }

    /** Crossings of zero going up between two times: the pitch. */
    private static int cycles(byte[] data, int fromMs, int toMs) {
        int cycles = 0;
        for (int i = fromMs * 16 + 1; i < toMs * 16; i++) {
            if (sample(data, i - 1) < 0 && sample(data, i) >= 0) {
                cycles++;
            }
        }
        return cycles;
    }

    @Test
    public void eightBeepsAQuarterOfASecondApartAndATail() {
        final byte[] data = VoiceChannelTest.beeps();
        // Two seconds of beeps and 0.4 s of silence, 16 kHz mono 16 bit.
        assertEquals(2 * 16000 * 2400 / 1000, data.length);
        for (int beep = 0; beep < 8; beep++) {
            final int start = beep * 250;
            assertTrue("beep " + beep + " is there", peak(data, start + 10, start + 80) > 7900);
            assertTrue("beep " + beep + " is not too loud", peak(data, start, start + 90) <= 8000);
            assertEquals("silence after beep " + beep, 0, peak(data, start + 90, start + 250));
        }
        assertEquals("the tail is silent", 0, peak(data, 2000, 2400));
    }

    @Test
    public void fourLowThenFourHigh() {
        final byte[] data = VoiceChannelTest.beeps();
        for (int beep = 0; beep < 8; beep++) {
            final int start = beep * 250;
            // 50 ms in the middle of the beep: 33 cycles at 660 Hz, 66 at 1320 Hz.
            final int cycles = cycles(data, start + 20, start + 70);
            if (beep < 4) {
                assertTrue("low beep " + beep + ": " + cycles, cycles >= 32 && cycles <= 34);
            } else {
                assertTrue("high beep " + beep + ": " + cycles, cycles >= 65 && cycles <= 67);
            }
        }
    }

    @Test
    public void eachBeepStartsAndEndsAtZero() {
        final byte[] data = VoiceChannelTest.beeps();
        for (int beep = 0; beep < 8; beep++) {
            final int first = beep * 250 * 16;
            final int last = first + 90 * 16 - 1;
            assertEquals(0, sample(data, first));
            assertEquals(0, sample(data, last));
            // The fade: the first millisecond stays well under the full level.
            assertTrue(peak(data, beep * 250, beep * 250 + 1) < 1500);
        }
    }

    @Test
    public void aRunSaysWhetherTheChannelWasClosedWhenItBegan() {
        final java.util.TimeZone utc = java.util.TimeZone.getTimeZone("UTC");
        // 19:52:05 UTC on 17 December 2026.
        final long at = 1797537125000L;
        assertEquals("beeps 19:52:05: silence 600 ms, channel closed (waited 0 ms)",
                VoiceChannelTest.describe(at, 600, 0, utc));
        assertEquals("beeps 19:52:05: silence 0 ms, channel closed (waited 1840 ms)",
                VoiceChannelTest.describe(at, 0, 1840, utc));
        assertEquals("beeps 19:52:05: silence 0 ms, channel still in use: not a measure",
                VoiceChannelTest.describe(at, 0, -1, utc));
    }
}
