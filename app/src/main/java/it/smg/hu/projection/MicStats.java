package it.smg.hu.projection;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * What the microphone does for Android Auto, for the statistics overlay.
 *
 * The phone (here the Carlinkit box) opens the microphone for Siri and for
 * calls, and closes it after. This keeps whether it is open and since when,
 * the capture settings, the level of what it hears, the data handed over and
 * the errors, plus the last few openings and closings. A level stuck near
 * silence while open means something else holds the microphone (the Honda's
 * voice mode, for one); a call with the microphone never opened means the box
 * did not ask Android Auto for it.
 *
 * Called from the native microphone thread (onRead) and from the main thread
 * (report, summary): everything under one lock.
 */
public final class MicStats {

    /** Peak under this (16-bit) for a whole window = silence: about -60 dBFS. */
    static final int SILENT_PEAK = 33;
    /** The level shown is the one of the last complete window. */
    static final long LEVEL_WINDOW_MS = 1000;
    /** Silence for this long while open is flagged ("SILENT"). */
    static final long SILENT_WARN_MS = 2000;
    private static final int MAX_EVENTS = 4;

    /** Time source, replaceable in tests. */
    interface Clock {
        long nowMs();
    }

    private static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public long nowMs() {
            return System.currentTimeMillis();
        }
    };

    private static final Object lock_ = new Object();
    private static Clock clock_ = SYSTEM_CLOCK;

    private static String config_ = "";
    /** " rec 48000 Hz" when the microphone is recorded faster than it is sent (AudioInput). */
    private static String capture_ = "";
    private static String voiceMode_ = "";
    /** " | answer after 230 ms" or " | answer first, open 230 ms": the last opening (onAnswer). */
    private static String answer_ = "";
    private static boolean open_;
    private static long openedAtMs_;
    private static int sessions_;
    private static int failures_;
    private static boolean lastOpenFailed_;
    /** The last opening hung inside the Honda's sound server and could not be freed (MicOpener). */
    private static boolean stuck_;
    private static long bytes_;
    private static int readErrors_;

    private static long windowStartMs_;
    private static int windowPeak_;
    private static double windowSumSquares_;
    private static long windowSamples_;
    private static int levelPeak_ = -1;
    private static double levelRms_ = -1;
    private static int sessionPeak_;
    /** The session that ended last: its loudest sample and its length; -1 before any. */
    private static int lastSessionPeak_ = -1;
    private static long lastSessionMs_;
    private static long silentSinceMs_ = -1;

    /** The pieces the voice leaves in, and how long they wait for the sending (AudioInput, MicQueue). */
    private static int pieceMs_;
    private static double waitAvgMs_ = -1;
    private static long waitMaxMs_;
    private static long droppedPieces_;
    /** How often the Honda hands over a block of the microphone, averaged. */
    private static double blockMs_ = -1;
    /** What the kernel granted the capture (/proc/asound), read once per opening. */
    private static String alsa_ = "";
    /** Each channel's level when both are recorded (MicChannels), the last full window. */
    private static double leftSum_;
    private static double rightSum_;
    private static long stereoFrames_;
    private static long stereoWindowStartMs_;
    private static double leftRms_ = -1;
    private static double rightRms_ = -1;
    /** The echo canceller's own line (EchoCanceller.Session.describe), empty while it is not asked for. */
    private static String echo_ = "";

    private static final ArrayDeque<String> events_ = new ArrayDeque<>();

    private MicStats() {
    }

    /** The capture settings, from the app's microphone settings. */
    public static void configure(int source, int sampleRate, int channels, int bits) {
        synchronized (lock_) {
            config_ = sourceName(source) + " " + sampleRate + " Hz " + (channels == 2 ? "stereo" : "mono")
                    + (bits == 8 ? " 8 bit" : "");
            sendRate_ = sampleRate;
            capture_ = "";
        }
    }

    /**
     * What the Honda's voice mode did at this opening ("off", "ecnc ok",
     * "ecnc failed ret -1", "bt timeout"...); a failure is also an event.
     */
    public static void onVoiceMode(String result) {
        synchronized (lock_) {
            voiceMode_ = result != null ? result : "";
            if (!voiceMode_.equals("off") && !voiceMode_.endsWith(" ok")) {
                addEvent("vr " + voiceMode_ + " " + time(clock_.nowMs()));
            }
        }
    }

    /** What the voice mode did at the last opening ("off", "ecnc ok"...); empty before any. */
    public static String voiceMode() {
        synchronized (lock_) {
            return voiceMode_;
        }
    }

    /**
     * How long the last opening took, and whether the phone had its answer
     * before it (Avanzate > Honda) or only after: a voice the phone holds
     * back for that answer loses as much of its beginning.
     */
    public static void onAnswer(boolean first, long openMs) {
        synchronized (lock_) {
            answer_ = first ? " | answer first, open " + Math.max(0, openMs) + " ms"
                    : " | answer after " + Math.max(0, openMs) + " ms";
        }
    }

    /** The phone asked for the microphone and the recording started. */
    public static void onOpened() {
        onOpened("");
    }

    /**
     * The same, saying what the opening took when it was not the first try
     * ("2nd try", "freed a stuck recording, 2nd try": MicOpener.Result.describe).
     */
    public static void onOpened(String how) {
        synchronized (lock_) {
            final long now = clock_.nowMs();
            open_ = true;
            openedAtMs_ = now;
            sessions_++;
            lastOpenFailed_ = false;
            stuck_ = false;
            bytes_ = 0;
            readErrors_ = 0;
            windowStartMs_ = 0;
            windowPeak_ = 0;
            windowSumSquares_ = 0;
            windowSamples_ = 0;
            levelPeak_ = -1;
            levelRms_ = -1;
            sessionPeak_ = 0;
            silentSinceMs_ = -1;
            addEvent("open " + time(now) + (how == null || how.isEmpty() ? "" : " (" + how + ")"));
        }
    }

    /** The phone asked for the microphone, but the recording did not start. */
    public static void onOpenFailed(String why) {
        onOpenFailed(why, false);
    }

    /**
     * The same; {@code stuck}: the opening hung inside the Honda's sound
     * server and could not be freed, so the microphone stays "in use" for
     * everyone until the head unit restarts.
     */
    public static void onOpenFailed(String why, boolean stuck) {
        synchronized (lock_) {
            failures_++;
            lastOpenFailed_ = true;
            stuck_ = stuck;
            addEvent("open failed (" + why + ") " + time(clock_.nowMs()));
        }
    }

    /**
     * {@code length} bytes were read into {@code buffer}, from index 0 (the
     * native side hands a fresh buffer each time); its byte order is the
     * native one. The level is measured only on 16-bit samples.
     */
    private static byte[] scratch_ = new byte[0];

    public static void onRead(ByteBuffer buffer, int length, boolean pcm16) {
        int max = 0;
        int min = 0;
        long sumSquares = 0;
        int samples = 0;
        if (pcm16 && buffer != null) {
            final int end = Math.min(length, buffer.capacity()) & ~1;
            if (end > 0) {
                // One bulk copy, then plain array reads: on Dalvik each
                // getShort(i) of a direct buffer was a native call of its own.
                // A duplicate, so the buffer the phone gets keeps its position.
                // The mic thread is the only caller: the copy is reused.
                byte[] bytes = scratch_;
                if (bytes.length < end) {
                    bytes = new byte[end];
                    scratch_ = bytes;
                }
                final ByteBuffer view = buffer.duplicate();
                view.clear();
                view.get(bytes, 0, end);
                final boolean little = buffer.order() == ByteOrder.LITTLE_ENDIAN;
                for (int i = 0; i < end; i += 2) {
                    final int sample = little
                            ? (bytes[i] & 0xff) | (bytes[i + 1] << 8)
                            : (bytes[i] << 8) | (bytes[i + 1] & 0xff);
                    if (sample > max) {
                        max = sample;
                    } else if (sample < min) {
                        min = sample;
                    }
                    sumSquares += sample * sample;
                }
                samples = end >> 1;
            }
        }
        final int peak = Math.max(max, -min);
        synchronized (lock_) {
            if (!open_) {
                return;
            }
            bytes_ += Math.max(0, length);
            if (samples == 0) {
                return;
            }
            final long now = clock_.nowMs();
            if (windowStartMs_ == 0) {
                windowStartMs_ = now;
            }
            if (peak > windowPeak_) {
                windowPeak_ = peak;
            }
            if (peak > sessionPeak_) {
                sessionPeak_ = peak;
            }
            windowSumSquares_ += sumSquares;
            windowSamples_ += samples;
            if (now - windowStartMs_ >= LEVEL_WINDOW_MS) {
                levelPeak_ = windowPeak_;
                levelRms_ = Math.sqrt(windowSumSquares_ / windowSamples_);
                if (levelPeak_ < SILENT_PEAK) {
                    if (silentSinceMs_ < 0) {
                        silentSinceMs_ = windowStartMs_;
                    }
                } else {
                    silentSinceMs_ = -1;
                }
                windowStartMs_ = now;
                windowPeak_ = 0;
                windowSumSquares_ = 0;
                windowSamples_ = 0;
            }
        }
    }

    /**
     * What the echo canceller is doing ("aec delay 384 ms | echo -16 dB..."),
     * or why it is not ("aec OFF: ..."); empty when the option is off. Kept
     * after the microphone closes, so a call can be read afterwards.
     */
    public static void onEcho(String text) {
        synchronized (lock_) {
            echo_ = text != null ? text : "";
        }
    }

    /** The pieces the voice leaves in (AudioInput.PIECE_MS), at each opening. */
    public static void onPieces(int pieceMs) {
        synchronized (lock_) {
            pieceMs_ = pieceMs;
            blockMs_ = -1;
            alsa_ = "";
            leftSum_ = 0;
            rightSum_ = 0;
            stereoFrames_ = 0;
            stereoWindowStartMs_ = 0;
            leftRms_ = -1;
            rightRms_ = -1;
            waitAvgMs_ = -1;
            waitMaxMs_ = 0;
            droppedPieces_ = 0;
        }
    }

    /**
     * The session took what had gathered for a message: its oldest piece had
     * waited {@code waitedMs}; {@code droppedPieces} so far went because the
     * sending fell behind.
     */
    public static void onTaken(long waitedMs, long droppedPieces) {
        synchronized (lock_) {
            if (!open_) {
                return;
            }
            final long waited = Math.max(0, waitedMs);
            waitAvgMs_ = waitAvgMs_ < 0 ? waited : waitAvgMs_ + (waited - waitAvgMs_) / 8.0;
            waitMaxMs_ = Math.max(waitMaxMs_, waited);
            droppedPieces_ = droppedPieces;
        }
    }

    private static int sendRate_;

    /** The rate the recording runs at, set at each opening; shown when not Android Auto's. */
    public static void onCaptureRate(int rate) {
        synchronized (lock_) {
            capture_ = rate != sendRate_ ? " rec " + rate + " Hz" : "";
        }
    }

    /** Recording at 48 kHz was asked for and the Honda refused it: the usual rate was used. */
    public static void onFastCaptureRefused(String why) {
        synchronized (lock_) {
            addEvent("48k refused (" + why + ") " + time(clock_.nowMs()));
        }
    }

    /** What the kernel granted the capture, e.g. "pcm1c 16000 Hz 2 ch, period 256 (16 ms), buffer 1024". */
    public static void onAlsa(String text) {
        synchronized (lock_) {
            alsa_ = text != null ? text : "";
        }
    }

    /** Both channels were recorded: each one's level, for the statistics (16-bit, little endian). */
    public static void onStereo(byte[] stereo, int length) {
        double left = 0;
        double right = 0;
        final int frames = length / 4;
        for (int f = 0; f < frames; f++) {
            final int at = 4 * f;
            final int l = (short) ((stereo[at] & 0xff) | (stereo[at + 1] << 8));
            final int r = (short) ((stereo[at + 2] & 0xff) | (stereo[at + 3] << 8));
            left += (double) l * l;
            right += (double) r * r;
        }
        synchronized (lock_) {
            if (!open_) {
                return;
            }
            final long now = clock_.nowMs();
            if (stereoWindowStartMs_ == 0) {
                stereoWindowStartMs_ = now;
            }
            leftSum_ += left;
            rightSum_ += right;
            stereoFrames_ += frames;
            if (now - stereoWindowStartMs_ >= LEVEL_WINDOW_MS && stereoFrames_ > 0) {
                leftRms_ = Math.sqrt(leftSum_ / stereoFrames_);
                rightRms_ = Math.sqrt(rightSum_ / stereoFrames_);
                leftSum_ = 0;
                rightSum_ = 0;
                stereoFrames_ = 0;
                stereoWindowStartMs_ = now;
            }
        }
    }

    /** A new block of the microphone came from the Honda, intervalMs after the last one. */
    public static void onBlock(long intervalMs) {
        synchronized (lock_) {
            if (!open_ || intervalMs <= 0) {
                return;
            }
            blockMs_ = blockMs_ < 0 ? intervalMs : blockMs_ + (intervalMs - blockMs_) / 8.0;
        }
    }

    /** A read failed while the microphone was open. */
    public static void onReadError() {
        synchronized (lock_) {
            if (open_) {
                readErrors_++;
            }
        }
    }

    /**
     * The microphone's device was lost after it had opened (closed while
     * suspended): taken until the head unit restarts, like a stuck opening.
     */
    public static void onDeviceLost(String why) {
        synchronized (lock_) {
            stuck_ = true;
            addEvent("lost (" + why + ") " + time(clock_.nowMs()));
        }
    }

    /**
     * The loudest sample of the opening that ended last (0 to 32767), -1 if
     * none has ended yet: what a test of the microphone goes by, whatever
     * the phone made of it.
     */
    public static int lastSessionPeak() {
        synchronized (lock_) {
            return lastSessionPeak_;
        }
    }

    /** How long that opening lasted, ms. */
    public static long lastSessionMs() {
        synchronized (lock_) {
            return lastSessionMs_;
        }
    }

    /** True while no recording can have the microphone until the head unit restarts. */
    public static boolean blocked() {
        synchronized (lock_) {
            return stuck_ && !open_;
        }
    }

    /** The phone closed the microphone (or the session ended). */
    public static void onClosed() {
        synchronized (lock_) {
            if (!open_) {
                return;
            }
            final long now = clock_.nowMs();
            open_ = false;
            lastSessionPeak_ = sessionPeak_;
            lastSessionMs_ = now - openedAtMs_;
            addEvent("close " + time(now) + " (" + duration(now - openedAtMs_) + ", peak "
                    + decibels(sessionPeak_) + ")");
        }
    }

    /**
     * Two lines for the overlay:
     * "mic open 12 s | peak -18 dB rms -35 dB | 384 KB | delay 26 ms max 64 | err 0 | opened x3 | DEFAULT 16000 Hz mono"
     * ("delay": a piece's length plus its wait for the sending, what the voice
     * spends in JazzPlay; "lost": pieces dropped when the sending fell behind;
     * "hw": how often the Honda hands over a block of the microphone, a delay
     * of its own before that; "mic-hw": the period the kernel granted and, with
     * both channels recorded, each one's level; "mic-aec": the echo canceller,
     * when asked for, see EchoCanceller.Session.describe)
     * "mic-evt open 22:03:10 | close 22:02:40 (8 s, peak -21 dB)" (newest first).
     */
    public static String report() {
        synchronized (lock_) {
            final long now = clock_.nowMs();
            final StringBuilder text = new StringBuilder("mic ");
            if (open_) {
                text.append("open ").append(duration(now - openedAtMs_));
                text.append(" | peak ").append(levelPeak_ < 0 ? "?" : decibels(levelPeak_));
                text.append(" rms ").append(levelRms_ < 0 ? "?" : decibels(levelRms_));
                if (silentSinceMs_ >= 0 && now - silentSinceMs_ >= SILENT_WARN_MS) {
                    text.append(" | SILENT ").append(duration(now - silentSinceMs_));
                }
                text.append(" | ").append(bytes_ / 1024).append(" KB");
                if (waitAvgMs_ >= 0) {
                    text.append(" | delay ").append(pieceMs_ + Math.round(waitAvgMs_)).append(" ms max ")
                            .append(pieceMs_ + waitMaxMs_);
                }
                if (droppedPieces_ > 0) {
                    text.append(" | lost ").append(droppedPieces_ * pieceMs_).append(" ms");
                }
                if (blockMs_ >= 0) {
                    text.append(" | hw ").append(Math.round(blockMs_)).append(" ms");
                }
                text.append(" | err ").append(readErrors_);
            } else if (stuck_) {
                text.append("BLOCKED: restart the head unit");
            } else {
                text.append(sessions_ == 0 ? "never opened" : "closed");
            }
            text.append(" | opened x").append(sessions_);
            if (failures_ > 0) {
                text.append(" failed x").append(failures_);
            }
            text.append(" | ").append(config_).append(capture_);
            if (!voiceMode_.isEmpty()) {
                text.append(" | vr ").append(voiceMode_);
            }
            text.append(answer_);
            if (open_ && (!alsa_.isEmpty() || leftRms_ >= 0)) {
                text.append("\nmic-hw ");
                if (!alsa_.isEmpty()) {
                    text.append(alsa_);
                }
                if (leftRms_ >= 0) {
                    if (!alsa_.isEmpty()) {
                        text.append(" | ");
                    }
                    text.append("L ").append(decibels(leftRms_)).append(" R ").append(decibels(rightRms_)).append(" rms");
                }
            }
            if (!echo_.isEmpty()) {
                text.append("\nmic-").append(echo_);
            }
            text.append("\nmic-evt ");
            if (events_.isEmpty()) {
                text.append('-');
            } else {
                boolean first = true;
                for (String event : events_) {
                    if (!first) {
                        text.append(" | ");
                    }
                    text.append(event);
                    first = false;
                }
            }
            return text.toString();
        }
    }

    /**
     * For the overlay's status pill: "mic open -18 dB", "mic SILENT", "mic
     * failed" (the last opening did not start), "mic closed", "mic -" (never asked).
     */
    public static String summary() {
        synchronized (lock_) {
            if (!open_) {
                if (stuck_) {
                    return "mic BLOCKED";
                }
                if (lastOpenFailed_) {
                    return "mic failed";
                }
                return sessions_ == 0 ? "mic -" : "mic closed";
            }
            final long now = clock_.nowMs();
            if (silentSinceMs_ >= 0 && now - silentSinceMs_ >= SILENT_WARN_MS) {
                return "mic SILENT";
            }
            return "mic open" + (levelPeak_ < 0 ? "" : " " + decibels(levelPeak_));
        }
    }

    /** The last measured window, peak and RMS (16-bit); -1 before one closes. */
    static double[] levelForTest() {
        synchronized (lock_) {
            return new double[] {levelPeak_, levelRms_};
        }
    }

    static void setClockForTest(Clock clock) {
        synchronized (lock_) {
            clock_ = clock != null ? clock : SYSTEM_CLOCK;
        }
    }

    static void resetForTest() {
        synchronized (lock_) {
            config_ = "";
            voiceMode_ = "";
            answer_ = "";
            open_ = false;
            openedAtMs_ = 0;
            sessions_ = 0;
            failures_ = 0;
            lastOpenFailed_ = false;
            stuck_ = false;
            bytes_ = 0;
            readErrors_ = 0;
            windowStartMs_ = 0;
            windowPeak_ = 0;
            windowSumSquares_ = 0;
            windowSamples_ = 0;
            levelPeak_ = -1;
            levelRms_ = -1;
            sessionPeak_ = 0;
            lastSessionPeak_ = -1;
            lastSessionMs_ = 0;
            silentSinceMs_ = -1;
            echo_ = "";
            events_.clear();
        }
    }

    private static void addEvent(String event) {
        events_.addFirst(event);
        while (events_.size() > MAX_EVENTS) {
            events_.removeLast();
        }
    }

    /** 16-bit magnitude as dBFS, rounded: 32767 → "0 dB", 3277 → "-20 dB", 0 → "-inf dB". */
    static String decibels(double magnitude) {
        if (magnitude <= 0) {
            return "-inf dB";
        }
        return Math.round(20.0 * Math.log10(magnitude / 32768.0)) + " dB";
    }

    private static String duration(long ms) {
        final long seconds = Math.max(0, ms) / 1000;
        return seconds < 120 ? seconds + " s" : (seconds / 60) + " min";
    }

    static String time(long ms) {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(ms));
    }

    // MediaRecorder.AudioSource values, by name (the overlay is in English).
    static String sourceName(int source) {
        switch (source) {
            case 0: return "DEFAULT";
            case 1: return "MIC";
            case 2: return "VOICE_UPLINK";
            case 3: return "VOICE_DOWNLINK";
            case 4: return "VOICE_CALL";
            case 5: return "CAMCORDER";
            case 6: return "VOICE_RECOGNITION";
            case 7: return "VOICE_COMMUNICATION";
            default: return "source " + source;
        }
    }
}
