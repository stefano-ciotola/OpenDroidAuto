package it.smg.hu.ui;

import static org.junit.Assert.assertEquals;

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
        final List<StatsSummary.Item> items = StatsSummary.items(VIDEO, HONDA, true, false, "mic closed");
        assertEquals("19 fps · 117 ms · sw · src AA · mic closed", StatsSummary.plain(items));
        assertEquals("117 ms sw AA mic", compact(items));
        assertEquals("WGGN", levels(items));
    }

    @Test
    public void latencyColours() {
        assertEquals('G', levels(StatsSummary.items("LAT avg 99 max 120 ms", null, true, false, null)).charAt(0));
        assertEquals('W', levels(StatsSummary.items("LAT avg 100 max 120 ms", null, true, false, null)).charAt(0));
        assertEquals('B', levels(StatsSummary.items("LAT avg 300 max 900 ms", null, true, false, null)).charAt(0));
    }

    @Test
    public void decoderSourceAndMic() {
        List<StatsSummary.Item> items = StatsSummary.items(VIDEO, "hu a96 v133 | src - | media off", true, true, "mic SILENT");
        assertEquals("19 fps · 117 ms · nvidia (overload) · src - · mic SILENT", StatsSummary.plain(items));
        assertEquals("WWBB", levels(items));
        items = StatsSummary.items(VIDEO, HONDA, false, false, "mic open -18 dB");
        assertEquals("nvidia", items.get(1).full);
        assertEquals("WWGG", levels(items));
        items = StatsSummary.items(VIDEO, HONDA, true, false, "mic failed");
        assertEquals('W', levels(items).charAt(3));
    }

    @Test
    public void beforeTheFirstReportAndWithoutHonda() {
        final List<StatsSummary.Item> items = StatsSummary.items(null, null, true, false, null);
        assertEquals("video · sw · mic -", StatsSummary.plain(items));
        assertEquals("video sw mic", compact(items));
        assertEquals("NGN", levels(items));
        assertEquals("30 fps · sw · mic -", StatsSummary.plain(StatsSummary.items("RX 29.6 fps 900 kb/s", null, true, false, "")));
    }
}
