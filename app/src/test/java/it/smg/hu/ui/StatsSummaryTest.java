package it.smg.hu.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class StatsSummaryTest {

    // As in the car photo of 4 December.
    private static final String VIDEO = "RX 19.0 fps 111 kb/s gap 203 ms | IN 19.0 | OUT 18.0 | SHOW 18.0 | up 0/4 ms\n"
            + "LAT avg 117 max 365 ms | in decoder 4 (max 5) | rel 32.7/202.7 ms | queue 0 (max 1) | drop 0 (tot 0)";
    private static final String HONDA = "hu a197 v197 | src AA | media on | keys on | return idle x1 | mic off | bt-guard off\n"
            + "hu-keys VOLUME_DOWN win(-65534,0) -> AA\nhu-evt call 0 | v 197";

    @Test
    public void everything() {
        assertEquals("19 fps · LAT 117 ms · sw · src AA · mic closed",
                StatsSummary.build(VIDEO, HONDA, true, false, "mic closed"));
    }

    @Test
    public void overloadAndNvidia() {
        assertEquals("19 fps · LAT 117 ms · nvidia (overload) · src AA · mic -",
                StatsSummary.build(VIDEO, HONDA, true, true, "mic -"));
        assertEquals("19 fps · LAT 117 ms · nvidia · src AA · mic -",
                StatsSummary.build(VIDEO, HONDA, false, false, "mic -"));
    }

    @Test
    public void beforeTheFirstFrameAndWithoutHonda() {
        assertEquals("sw · mic open -18 dB", StatsSummary.build("Waiting for video…", null, true, false, "mic open -18 dB"));
        assertEquals("sw", StatsSummary.build(null, null, true, false, null));
    }

    @Test
    public void roundsTheFrameRateAndReadsTheSourceWhenOff() {
        assertEquals("30 fps · nvidia · src -",
                StatsSummary.build("RX 29.6 fps 900 kb/s", "hu a96 v133 | src - | media off", false, false, ""));
    }
}
