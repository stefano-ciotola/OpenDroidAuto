package it.smg.hu.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class StatsSummaryTest {

    // As in the car photo of 4 December.
    private static final String VIDEO = "RX 19.0 fps 111 kb/s gap 203 ms | IN 19.0 | OUT 18.0 | SHOW 18.0 | up 0/4 ms\n"
            + "LAT avg 117 max 365 ms | in decoder 4 (max 5) | rel 32.7/202.7 ms | queue 0 (max 1) | drop 0 (tot 0)";
    private static final String HONDA = "hu a197 v197 | src AA | media on | keys on | return idle x1 | mic off | bt-guard off\n"
            + "hu-keys VOLUME_DOWN win(-65534,0) -> AA\nhu-evt call 0 | v 197";

    private static String levels(List<StatsSummary.Item> items) {
        final StringBuilder text = new StringBuilder();
        for (StatsSummary.Item item : items) {
            text.append(item.level.name().charAt(0));
        }
        return text.toString();
    }

    private static String compact(List<StatsSummary.Item> items) {
        final StringBuilder text = new StringBuilder();
        for (StatsSummary.Item item : items) {
            if (text.length() > 0) {
                text.append(' ');
            }
            text.append(item.compact);
        }
        return text.toString();
    }

    @Test
    public void carPhoto() {
        final List<StatsSummary.Item> items = StatsSummary.items(VIDEO, HONDA, true, false, "mic closed", "audio -");
        assertEquals("19 fps · 117 ms · sw · src AA · audio - · mic closed", StatsSummary.plain(items));
        assertEquals("117 ms sw AA audio mic", compact(items));
        assertEquals("WGGNN", levels(items));
    }

    @Test
    public void latencyColours() {
        assertEquals('G', levels(StatsSummary.items("LAT avg 99 max 120 ms", null, true, false, null, null)).charAt(0));
        assertEquals('W', levels(StatsSummary.items("LAT avg 100 max 120 ms", null, true, false, null, null)).charAt(0));
        assertEquals('B', levels(StatsSummary.items("LAT avg 300 max 900 ms", null, true, false, null, null)).charAt(0));
    }

    @Test
    public void decoderSourceAndMic() {
        List<StatsSummary.Item> items = StatsSummary.items(VIDEO, "hu a96 v133 | src - | media off", true, true,
                "mic SILENT", null);
        assertEquals("19 fps · 117 ms · nvidia (overload) · src - · audio - · mic SILENT", StatsSummary.plain(items));
        assertEquals("WWBNB", levels(items));
        items = StatsSummary.items(VIDEO, HONDA, false, false, "mic open -18 dB", "audio -");
        assertEquals("nvidia", items.get(1).full);
        assertEquals("WWGNG", levels(items));
        items = StatsSummary.items(VIDEO, HONDA, true, false, "mic failed", "audio -");
        assertEquals('W', levels(items).charAt(4));
        // Stuck in the head unit's sound server: nothing works until it restarts.
        items = StatsSummary.items(VIDEO, HONDA, true, false, "mic BLOCKED", "audio -");
        assertEquals('B', levels(items).charAt(4));
        assertTrue(StatsSummary.plain(items).endsWith("mic BLOCKED"));
    }

    @Test
    public void sound() {
        assertEquals('G', levels(StatsSummary.items(VIDEO, HONDA, true, false, null, "audio media -12 dB")).charAt(3));
        assertEquals('W', levels(StatsSummary.items(VIDEO, HONDA, true, false, null, "audio silent")).charAt(3));
        assertEquals('B', levels(StatsSummary.items(VIDEO, HONDA, true, false, null, "audio err")).charAt(3));
        assertEquals('N', levels(StatsSummary.items(VIDEO, HONDA, true, false, null, "audio waiting")).charAt(3));
        // The Honda's audio power off wins over whatever arrives: the no-sound evening of 5 December.
        final List<StatsSummary.Item> items = StatsSummary.items(VIDEO,
                "hu a197 v197 | src AA | pwr OFF | media on | keys on", true, false, "mic failed", "audio media -12 dB");
        assertEquals('B', levels(items).charAt(3));
        assertEquals("audio OFF", items.get(3).compact);
        assertEquals("Honda audio OFF · audio media -12 dB", items.get(3).full);
        assertEquals('G', levels(StatsSummary.items(VIDEO, "hu a197 v197 | src AA | pwr on | media on", true, false,
                null, "audio media -12 dB")).charAt(3));
    }

    @Test
    public void beforeTheFirstReportAndWithoutHonda() {
        final List<StatsSummary.Item> items = StatsSummary.items(null, null, true, false, null, null);
        assertEquals("video · sw · audio - · mic -", StatsSummary.plain(items));
        assertEquals("video sw audio mic", compact(items));
        assertEquals("NGNN", levels(items));
        assertEquals("30 fps · sw · audio - · mic -",
                StatsSummary.plain(StatsSummary.items("RX 29.6 fps 900 kb/s", null, true, false, "", "")));
    }
}
