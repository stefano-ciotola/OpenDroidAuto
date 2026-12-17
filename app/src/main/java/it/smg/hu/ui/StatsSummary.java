package it.smg.hu.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The statistics overlay's status pill: five items, each with a colour for a
 * glance while driving and a short and a full text.
 *
 * - video: the latency (green under 100 ms, amber under 300, red above), and
 *   the frame rate in the full text;
 * - decoder: software (green) or Nvidia (amber, slower; "overload" after the
 *   safety net switched to it);
 * - source: whether Android Auto holds the Honda's audio source (green) or not
 *   (red); left out without the Honda integration;
 * - sound: what arrives from the phone (AudioStats): sound (green), silence
 *   (amber), the AudioTrack failing (red), nothing (grey); red "audio OFF"
 *   when the Honda's audio power is off, whatever arrives;
 * - microphone: open and hearing (green), open but silent (red), last opening
 *   failed (amber), closed (grey).
 *
 * Taken from the texts of the overlay's sections, so nothing new to collect.
 */
final class StatsSummary {

    enum Level { GOOD, WARN, BAD, NONE }

    static final class Item {
        final Level level;
        final String compact;
        final String full;

        Item(Level level, String compact, String full) {
            this.level = level;
            this.compact = compact;
            this.full = full;
        }
    }

    static final int LATENCY_GOOD_MS = 100;
    static final int LATENCY_WARN_MS = 300;

    private static final Pattern RX_FPS = Pattern.compile("RX ([0-9]+(?:\\.[0-9]+)?) fps");
    private static final Pattern LATENCY = Pattern.compile("LAT avg ([0-9]+)");
    private static final Pattern SOURCE = Pattern.compile("\\| src (\\S+)");
    private static final Pattern POWER = Pattern.compile("\\| pwr (\\S+)");

    private StatsSummary() {
    }

    static List<Item> items(String videoReport, String hondaStatus, boolean software, boolean overloaded,
                            String micSummary, String audioSummary) {
        final List<Item> items = new ArrayList<>(5);

        String fps = null;
        int latency = -1;
        if (videoReport != null) {
            Matcher matcher = RX_FPS.matcher(videoReport);
            if (matcher.find()) {
                fps = Math.round(Double.parseDouble(matcher.group(1))) + " fps";
            }
            matcher = LATENCY.matcher(videoReport);
            if (matcher.find()) {
                latency = Integer.parseInt(matcher.group(1));
            }
        }
        final String latencyText = latency >= 0 ? latency + " ms" : null;
        final Level videoLevel = latency < 0 ? Level.NONE
                : latency < LATENCY_GOOD_MS ? Level.GOOD : latency < LATENCY_WARN_MS ? Level.WARN : Level.BAD;
        items.add(new Item(videoLevel, latencyText != null ? latencyText : "video",
                join(fps, latencyText, "video")));

        if (overloaded) {
            items.add(new Item(Level.WARN, "nvidia", "nvidia (overload)"));
        } else if (software) {
            items.add(new Item(Level.GOOD, "sw", "sw"));
        } else {
            items.add(new Item(Level.WARN, "nvidia", "nvidia"));
        }

        if (hondaStatus != null) {
            final Matcher matcher = SOURCE.matcher(hondaStatus);
            if (matcher.find()) {
                final String source = matcher.group(1);
                items.add(new Item("AA".equals(source) ? Level.GOOD : Level.BAD, source, "src " + source));
            }
        }

        boolean powerOff = false;
        if (hondaStatus != null) {
            final Matcher matcher = POWER.matcher(hondaStatus);
            powerOff = matcher.find() && "OFF".equals(matcher.group(1));
        }
        final String audio = audioSummary != null && !audioSummary.isEmpty() ? audioSummary : "audio -";
        if (powerOff) {
            items.add(new Item(Level.BAD, "audio OFF", "Honda audio OFF · " + audio));
        } else {
            final Level audioLevel = audio.startsWith("audio err") ? Level.BAD
                    : audio.startsWith("audio silent") ? Level.WARN
                    : audio.equals("audio -") || audio.startsWith("audio waiting") ? Level.NONE : Level.GOOD;
            items.add(new Item(audioLevel, "audio", audio));
        }

        final String mic = micSummary != null && !micSummary.isEmpty() ? micSummary : "mic -";
        final Level micLevel = mic.contains("SILENT") || mic.contains("BLOCKED") ? Level.BAD
                : mic.startsWith("mic open") ? Level.GOOD
                : mic.startsWith("mic failed") ? Level.WARN : Level.NONE;
        items.add(new Item(micLevel, "mic", mic));
        return items;
    }

    /** The full texts on one line, for the saved snapshot and the tests. */
    static String plain(List<Item> items) {
        final StringBuilder text = new StringBuilder();
        for (Item item : items) {
            if (text.length() > 0) {
                text.append(" · ");
            }
            text.append(item.full);
        }
        return text.toString();
    }

    private static String join(String first, String second, String fallback) {
        if (first != null && second != null) {
            return first + " · " + second;
        }
        if (first != null) {
            return first;
        }
        return second != null ? second : fallback;
    }
}
