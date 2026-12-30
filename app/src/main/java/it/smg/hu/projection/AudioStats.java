package it.smg.hu.projection;

import it.smg.hu.config.DriveTrace;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What Android Auto's sound channels do, for the statistics overlay: for each
 * channel (media, speech, system) whether the phone started it and since
 * when, what reached it (data, last packet, level) and what the AudioTrack
 * made of it. It tells apart "the box sends nothing" (nothing received),
 * "the box sends silence" (received, level -inf) and "the box sends sound the
 * Honda does not play" (received with a level: then it is the Honda's side,
 * its audio power or its source).
 *
 * Called from the session threads (packets, start, stop), the playback
 * threads (track failures) and the main thread (report, summary): one lock.
 */
public final class AudioStats {

    /** Peak under this (16-bit) for a whole window = silence: about -60 dBFS. */
    static final int SILENT_PEAK = 33;
    /** The level shown is the one of the last complete window. */
    static final long LEVEL_WINDOW_MS = 1000;
    /** Data within this long counts as "receiving". */
    static final long RECENT_MS = 3000;
    /**
     * How each sound begins (the "out-on" lines): a 10 ms piece counts as
     * sound from this peak up, about -40 dBFS...
     */
    static final int ONSET_SOUND_PEAK = 328;
    /** ...and a sound still silent after this long is noted as such. */
    static final int ONSET_MAX_MS = 500;
    private static final int MAX_ONSETS = 3;

    /** Time source, replaceable in tests. */
    interface Clock {
        long nowMs();
    }

    private static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public long nowMs() {
            // Channel intervals must survive a wall-clock correction at startup.
            return android.os.SystemClock.elapsedRealtime();
        }
    };

    private static final class Channel {
        String format = "";
        int streamType;
        boolean started;
        long startedAtMs;
        int starts;
        long bytes;
        long packets;
        long packetsAtStart;
        long firstPcmMs;
        long startupSamples;
        int startupPeak;
        long drops;
        long lastPacketMs = -1;
        long windowStartMs;
        int windowPeak;
        double windowSumSquares;
        long windowSamples;
        int levelPeak = -1;
        double levelRms = -1;
        int trackFailures;
        String lastFailure;
        int writeErrors;
        boolean errorSinceStart;
        int leadInMs;
        int holdMs;
        int resumes;
        /** Voice sounds played with the music on every speaker, and on the navigator interruption (VoiceRoute). */
        int onMusic;
        int onNavi;
        /** Voice tracks the music's channel refused, which went on the interruption instead. */
        int fallbacks;
        String lastFallback;
        int sampleRate;
        int channelCount;
        boolean pcm16;
        /** A sound started and its beginning is being measured (see onsets). */
        boolean onsetPending;
        /** That sound carried on a track held open: the Honda's channel was already switched. */
        boolean onsetHeld;
        long onsetStartMs;
        long onsetWaitMs = -1;
        long firstSignalMs = -1;
        int onsetFrames;
        int onsetWindowPeak;
        int onsetFirstPeak;
        /**
         * How the last sounds began, newest first: "new quiet 60 ms first -58
         * dB wait 41 ms". A voice that starts with some silence and a low
         * first piece arrived whole; one that is loud from its first 10 ms
         * was already cut when the box sent it.
         */
        final java.util.ArrayDeque<String> onsets = new java.util.ArrayDeque<>();
    }

    private static final Object lock_ = new Object();
    private static Clock clock_ = SYSTEM_CLOCK;
    private static final Map<String, Channel> channels_ = new LinkedHashMap<>();

    private AudioStats() {
    }

    /** "MediaAudioOutput" → "media". */
    static String shortName(String channel) {
        if (channel == null) {
            return "?";
        }
        final String name = channel.endsWith("AudioOutput")
                ? channel.substring(0, channel.length() - "AudioOutput".length()) : channel;
        return name.toLowerCase(java.util.Locale.US);
    }

    private static Channel channel(String name) {
        final String key = shortName(name);
        Channel channel = channels_.get(key);
        if (channel == null) {
            channel = new Channel();
            channels_.put(key, channel);
        }
        return channel;
    }

    /** The channel's format and the Android stream it plays on. */
    public static void configure(String channel, int sampleRate, int channels, int bits, int streamType) {
        synchronized (lock_) {
            final Channel ch = channel(channel);
            ch.format = sampleRate + " Hz " + (channels == 2 ? "stereo" : channels == 1 ? "mono"
                    : channels + "ch") + (bits == 16 ? "" : " " + bits + " bit");
            ch.streamType = streamType;
            ch.sampleRate = sampleRate;
            ch.channelCount = Math.max(1, channels);
            ch.pcm16 = bits == 16;
        }
    }

    /** The stream of the channel's next track, chosen at each sound for the voice (VoiceRoute). */
    public static void onStreamType(String channel, int streamType) {
        synchronized (lock_) {
            channel(channel).streamType = streamType;
        }
    }

    /** The chosen stream refused the track ({@code why}); it opened on the fallback stream. */
    public static void onFallback(String channel, String why) {
        synchronized (lock_) {
            final Channel ch = channel(channel);
            ch.fallbacks++;
            ch.lastFallback = why;
        }
    }

    /** A voice sound starts with the music on every speaker (true) or on the navigator interruption. */
    public static void onVoiceRoute(String channel, boolean withMusic) {
        synchronized (lock_) {
            final Channel ch = channel(channel);
            if (withMusic) {
                ch.onMusic++;
            } else {
                ch.onNavi++;
            }
        }
    }

    static void onDrop(String channel) {
        synchronized (lock_) {
            channel(channel).drops++;
        }
    }

    /**
     * A packet from the phone ({@code data}, 16-bit little-endian PCM);
     * {@code dropped}: the queue was full and the oldest packet went.
     * Returns the packet's peak.
     */
    public static int onPacket(String channel, byte[] data, boolean dropped) {
        // Every sample of every packet goes through here, music included
        // (96,000 a second): integer work only. The high byte's sign carries
        // the sample's, and a square of 16 bits plus a packet's sum of them
        // fit an int and a long exactly, as they fitted the doubles before.
        int max = 0;
        int min = 0;
        long sumSquares = 0;
        int samples = 0;
        if (data != null) {
            final int end = data.length & ~1;
            for (int i = 0; i < end; i += 2) {
                final int sample = (data[i] & 0xff) | (data[i + 1] << 8);
                if (sample > max) {
                    max = sample;
                } else if (sample < min) {
                    min = sample;
                }
                sumSquares += sample * sample;
            }
            samples = end >> 1;
        }
        final int peak = Math.max(max, -min);
        synchronized (lock_) {
            final Channel ch = channel(channel);
            final long now = clock_.nowMs();
            ch.packets++;
            ch.bytes += data != null ? data.length : 0;
            if (dropped) {
                ch.drops++;
            }
            ch.lastPacketMs = now;
            if (samples == 0) {
                return peak;
            }
            if (ch.started && ch.pcm16 && ch.startupPeak <= SILENCE_MAX) {
                if (ch.startupSamples == 0) ch.firstPcmMs = now;
                ch.startupSamples += samples;
                ch.startupPeak = Math.max(ch.startupPeak, peak);
            }
            if (ch.onsetPending) {
                measureOnset(channel, ch, data, now);
            }
            // The 10 ms onset analysis ends at 500 ms. Keep watching the
            // already computed peak so long silence can be told from late data.
            if (ch.started && ch.pcm16 && ch.firstSignalMs < 0 && peak >= ONSET_SOUND_PEAK) {
                ch.firstSignalMs = Math.max(0, now - ch.startedAtMs);
                if (DriveTrace.enabled()) {
                    DriveTrace.event("signal " + shortName(channel) + " firstPacketMs=" + ch.onsetWaitMs
                            + " firstSignalMs=" + ch.firstSignalMs);
                }
            }
            if (ch.windowStartMs == 0) {
                ch.windowStartMs = now;
            }
            if (peak > ch.windowPeak) {
                ch.windowPeak = peak;
            }
            ch.windowSumSquares += sumSquares;
            ch.windowSamples += samples;
            if (now - ch.windowStartMs >= LEVEL_WINDOW_MS) {
                ch.levelPeak = ch.windowPeak;
                ch.levelRms = Math.sqrt(ch.windowSumSquares / ch.windowSamples);
                ch.windowStartMs = now;
                ch.windowPeak = 0;
                ch.windowSumSquares = 0;
                ch.windowSamples = 0;
            }
        }
        return peak;
    }

    /**
     * The beginning of a sound, 10 ms at a time, until its first piece with
     * sound in it (or ONSET_MAX_MS of silence): how long the phone took to
     * send it after the start, the level of its very first piece and how much
     * silence came before the sound. Under the lock.
     */
    private static void measureOnset(String name, Channel ch, byte[] data, long now) {
        if (!ch.pcm16 || ch.sampleRate <= 0) {
            ch.onsetPending = false;
            return;
        }
        if (ch.onsetWaitMs < 0) {
            ch.onsetWaitMs = Math.max(0, now - ch.onsetStartMs);
        }
        final int windowFrames = Math.max(1, ch.sampleRate / 100);
        final int frameBytes = 2 * ch.channelCount;
        final int end = data.length - data.length % frameBytes;
        for (int at = 0; at < end; at += frameBytes) {
            for (int c = 0; c < ch.channelCount; c++) {
                final int sample = (data[at + 2 * c] & 0xff) | (data[at + 2 * c + 1] << 8);
                final int magnitude = sample < 0 ? -sample : sample;
                if (magnitude > ch.onsetWindowPeak) {
                    ch.onsetWindowPeak = magnitude;
                }
            }
            ch.onsetFrames++;
            if (ch.onsetFrames % windowFrames != 0) {
                continue;
            }
            final int windows = ch.onsetFrames / windowFrames;
            if (windows == 1) {
                ch.onsetFirstPeak = ch.onsetWindowPeak;
            }
            final boolean sound = ch.onsetWindowPeak >= ONSET_SOUND_PEAK;
            ch.onsetWindowPeak = 0;
            if (sound || windows * 10 >= ONSET_MAX_MS) {
                final String onset = (ch.onsetHeld ? "held" : "new") + " quiet "
                        + (sound ? Integer.toString((windows - 1) * 10) : ONSET_MAX_MS + "+") + " ms first "
                        + MicStats.decibels(ch.onsetFirstPeak) + " wait " + ch.onsetWaitMs + " ms";
                ch.onsets.addFirst(onset);
                while (ch.onsets.size() > MAX_ONSETS) {
                    ch.onsets.removeLast();
                }
                ch.onsetPending = false;
                log("onset " + shortName(name) + ": " + onset);
                return;
            }
        }
    }

    /** To logcat, where there is one (not in the tests on a PC). */
    private static void log(String message) {
        DriveTrace.event(message);
        try {
            if (it.smg.libs.common.Log.isInfo()) {
                it.smg.libs.common.Log.i("AudioStats", message);
            }
        } catch (Throwable ignored) {
            // Nothing to say it with.
        }
    }

    enum StartProblem { NONE, NO_PACKETS, DIGITAL_SILENCE }

    // The failed Honda prompt peaked at about -90 dBFS (one PCM16 count).
    // Stay far below the -40 dB onset detector to protect quiet introductions.
    private static final int SILENCE_MAX = 3;

    // Release only needs startup evidence for the single grant check. Stop at
    // the first non-silent sample. Never compute RMS or keep PCM for diagnostics.
    static boolean observeStartup(String name, byte[] data) {
        synchronized (lock_) {
            Channel ch = channel(name);
            long now = clock_.nowMs();
            if (!ch.started || ch.errorSinceStart || now - ch.startedAtMs > 3500) return false;
            ch.packets++;
            ch.lastPacketMs = now;
            if (!ch.pcm16 || ch.startupPeak > SILENCE_MAX) return false;
            int samples = data.length / 2;
            if (ch.startupSamples == 0) ch.firstPcmMs = now;
            ch.startupSamples += samples;
            for (int i = 0; i < samples * 2; i += 2) {
                int sample = (data[i] & 255) | (data[i + 1] << 8);
                if (sample < -SILENCE_MAX || sample > SILENCE_MAX) {
                    ch.startupPeak = Math.abs(sample);
                    return false;
                }
            }
            return true;
        }
    }

    static StartProblem startProblem(String name, long grantAt, long now) {
        synchronized (lock_) {
            Channel ch = channels_.get(name);
            if (ch == null || !ch.started || ch.errorSinceStart || ch.startedAtMs < grantAt
                    || now - ch.startedAtMs < 1000) return StartProblem.NONE;
            if (ch.packets == ch.packetsAtStart) return StartProblem.NO_PACKETS;
            // Require both a second of samples and a second of real time.
            // One isolated silent packet, a burst or silence after speech is insufficient.
            if (ch.pcm16 && ch.sampleRate > 0 && ch.channelCount > 0
                    && ch.startupPeak <= SILENCE_MAX && ch.firstPcmMs >= ch.startedAtMs
                    && ch.startupSamples >= (long) ch.sampleRate * ch.channelCount
                    && ch.lastPacketMs - ch.firstPcmMs >= 1000
                    && now >= ch.lastPacketMs && now - ch.lastPacketMs <= 300) {
                return StartProblem.DIGITAL_SILENCE;
            }
            return StartProblem.NONE;
        }
    }

    /** The phone started the channel (playback begins). */
    public static void onStart(String channel) {
        DriveTrace.event("start " + channel);
        synchronized (lock_) {
            final Channel ch = channel(channel);
            if (!ch.started) {
                ch.started = true;
                ch.startedAtMs = clock_.nowMs();
                ch.packetsAtStart = ch.packets;
                ch.startupSamples = 0;
                ch.startupPeak = 0;
                ch.firstPcmMs = -1;
                ch.starts++;
                ch.errorSinceStart = false;
                ch.onsetPending = true;
                ch.onsetHeld = false;
                ch.onsetStartMs = ch.startedAtMs;
                ch.onsetWaitMs = -1;
                ch.firstSignalMs = -1;
                ch.onsetFrames = 0;
                ch.onsetWindowPeak = 0;
                ch.onsetFirstPeak = 0;
            }
        }
    }

    /** The lead-in and hold in use for the channel (VoiceHold), set at each start. */
    public static void onPadding(String channel, int leadInMs, int holdMs) {
        synchronized (lock_) {
            final Channel ch = channel(channel);
            ch.leadInMs = leadInMs;
            ch.holdMs = holdMs;
        }
    }

    /** The phone started the channel again while its track was held open: no fade, no lead-in. */
    public static void onResumed(String channel) {
        synchronized (lock_) {
            final Channel ch = channel(channel);
            ch.resumes++;
            ch.onsetHeld = true;
        }
    }

    /** The phone stopped or suspended the channel. */
    public static void onStop(String channel) {
        DriveTrace.event("stop " + channel);
        synchronized (lock_) {
            Channel ch = channel(channel);
            ch.started = false;
            ch.onsetPending = false;
        }
    }

    /** The AudioTrack could not be made or started. */
    public static void onTrackFailed(String channel, String why) {
        DriveTrace.event("track failed " + channel + " " + why);
        synchronized (lock_) {
            final Channel ch = channel(channel);
            ch.trackFailures++;
            ch.lastFailure = why;
            ch.errorSinceStart = true;
        }
    }

    /** AudioTrack.write returned an error code. */
    public static void onWriteError(String channel, int code) {
        DriveTrace.event("write failed " + channel + " " + code);
        synchronized (lock_) {
            final Channel ch = channel(channel);
            ch.writeErrors++;
            ch.lastFailure = "write " + code;
            ch.errorSinceStart = true;
        }
    }

    /**
     * One line per channel the session made, e.g.
     * "out media 48000 Hz stereo s3 | playing 12 s | 1152 KB 230 pkt, last 0.2 s | peak -12 dB rms -25 dB | starts 2"
     * "out speech 16000 Hz mono s3 | stopped | nothing received | starts 0",
     * and for a voice channel how its last sounds began, newest first:
     * "out-on speech: new quiet 60 ms first -58 dB wait 41 ms | held quiet 0 ms first -9 dB wait 38 ms".
     */
    public static String report() {
        synchronized (lock_) {
            if (channels_.isEmpty()) {
                return "out - (no sound channel opened yet)";
            }
            final long now = clock_.nowMs();
            final StringBuilder text = new StringBuilder();
            for (Map.Entry<String, Channel> entry : channels_.entrySet()) {
                final Channel ch = entry.getValue();
                if (text.length() > 0) {
                    text.append('\n');
                }
                text.append("out ").append(entry.getKey()).append(' ').append(ch.format).append(" s").append(ch.streamType);
                text.append(" | ").append(ch.started ? "playing " + duration(now - ch.startedAtMs) : "stopped");
                if (ch.packets == 0) {
                    text.append(" | nothing received");
                } else {
                    text.append(" | ").append(ch.bytes / 1024).append(" KB ").append(ch.packets).append(" pkt, last ")
                            .append(seconds(now - ch.lastPacketMs));
                    text.append(" | peak ").append(ch.levelPeak < 0 ? "?" : MicStats.decibels(ch.levelPeak))
                            .append(" rms ").append(ch.levelRms < 0 ? "?" : MicStats.decibels(ch.levelRms));
                }
                text.append(" | starts ").append(ch.starts);
                if (DriveTrace.enabled() && ch.started && ch.packets == ch.packetsAtStart) {
                    text.append(" | no PCM for ").append(now - ch.startedAtMs).append(" ms");
                }
                if (ch.onsetWaitMs >= 0) {
                    text.append(" | first packet ").append(ch.onsetWaitMs).append(" ms, signal ");
                    if (ch.firstSignalMs < 0) text.append("-");
                    else text.append(ch.firstSignalMs).append(" ms");
                }
                if (ch.onMusic > 0 || ch.onNavi > 0) {
                    text.append(" | all speakers x").append(ch.onMusic).append(", navi x").append(ch.onNavi);
                }
                if (ch.fallbacks > 0) {
                    text.append(" | fallback x").append(ch.fallbacks).append(" (").append(ch.lastFallback).append(')');
                }
                if (ch.leadInMs > 0 || ch.holdMs > 0) {
                    text.append(" | lead ").append(ch.leadInMs).append(" ms, kept open x").append(ch.resumes);
                }
                if (ch.drops > 0) {
                    text.append(" | drops ").append(ch.drops);
                }
                if (ch.trackFailures > 0 || ch.writeErrors > 0) {
                    text.append(" | ERR track x").append(ch.trackFailures).append(" write x").append(ch.writeErrors)
                            .append(" (").append(ch.lastFailure).append(')');
                }
                if (!ch.onsets.isEmpty() && !"media".equals(entry.getKey())) {
                    // How the voice's last sounds began (see Channel.onsets).
                    text.append("\nout-on ").append(entry.getKey()).append(": ");
                    boolean first = true;
                    for (String onset : ch.onsets) {
                        if (!first) {
                            text.append(" | ");
                        }
                        text.append(onset);
                        first = false;
                    }
                }
            }
            return text.toString();
        }
    }

    /**
     * For the status pill: "audio media -12 dB" (sound arriving), "audio
     * silent" (data arriving, all silence), "audio err" (the AudioTrack
     * failed since the channel started), "audio waiting" (started, nothing
     * arriving), "audio -" (nothing started).
     */
    public static String summary() {
        synchronized (lock_) {
            final long now = clock_.nowMs();
            String loud = null;
            int loudPeak = -1;
            boolean receiving = false;
            boolean started = false;
            for (Map.Entry<String, Channel> entry : channels_.entrySet()) {
                final Channel ch = entry.getValue();
                if (ch.started && ch.errorSinceStart) {
                    return "audio err";
                }
                started |= ch.started;
                if (ch.lastPacketMs >= 0 && now - ch.lastPacketMs <= RECENT_MS) {
                    receiving = true;
                    if (ch.levelPeak >= SILENT_PEAK && ch.levelPeak > loudPeak) {
                        loudPeak = ch.levelPeak;
                        loud = entry.getKey();
                    }
                }
            }
            if (loud != null) {
                return "audio " + loud + " " + MicStats.decibels(loudPeak);
            }
            if (receiving) {
                return "audio silent";
            }
            return started ? "audio waiting" : "audio -";
        }
    }

    /** The channel's last measured window, peak and RMS (16-bit); -1 before one closes. */
    static double[] levelForTest(String channel) {
        synchronized (lock_) {
            final Channel ch = channel(channel);
            return new double[] {ch.levelPeak, ch.levelRms};
        }
    }

    static void setClockForTest(Clock clock) {
        synchronized (lock_) {
            clock_ = clock != null ? clock : SYSTEM_CLOCK;
        }
    }

    static void resetForTest() {
        synchronized (lock_) {
            channels_.clear();
        }
    }

    private static String duration(long ms) {
        final long seconds = Math.max(0, ms) / 1000;
        return seconds < 120 ? seconds + " s" : (seconds / 60) + " min";
    }

    private static String seconds(long ms) {
        final long tenths = Math.max(0, ms) / 100;
        return (tenths / 10) + "." + (tenths % 10) + " s";
    }
}
