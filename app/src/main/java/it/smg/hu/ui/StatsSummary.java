package it.smg.hu.ui;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one line the statistics overlay shows with its sections closed:
 * "19 fps · LAT 117 ms · sw · src AA · mic closed", what to glance at while
 * driving. Taken from the texts of the sections; parts not known yet are left out.
 */
final class StatsSummary {

    private static final Pattern RX_FPS = Pattern.compile("RX ([0-9]+(?:\\.[0-9]+)?) fps");
    private static final Pattern LATENCY = Pattern.compile("LAT avg ([0-9]+)");
    private static final Pattern SOURCE = Pattern.compile("\\| src (\\S+)");
    private static final String SEPARATOR = " · ";

    private StatsSummary() {
    }

    static String build(String videoReport, String hondaStatus, boolean software, boolean overloaded,
                        String micSummary) {
        final StringBuilder text = new StringBuilder();
        if (videoReport != null) {
            Matcher matcher = RX_FPS.matcher(videoReport);
            if (matcher.find()) {
                append(text, Math.round(Double.parseDouble(matcher.group(1))) + " fps");
            }
            matcher = LATENCY.matcher(videoReport);
            if (matcher.find()) {
                append(text, "LAT " + matcher.group(1) + " ms");
            }
        }
        append(text, overloaded ? "nvidia (overload)" : software ? "sw" : "nvidia");
        if (hondaStatus != null) {
            final Matcher matcher = SOURCE.matcher(hondaStatus);
            if (matcher.find()) {
                append(text, "src " + matcher.group(1));
            }
        }
        if (micSummary != null && !micSummary.isEmpty()) {
            append(text, micSummary);
        }
        return text.toString();
    }

    private static void append(StringBuilder text, String part) {
        if (text.length() > 0) {
            text.append(SEPARATOR);
        }
        text.append(part);
    }
}
