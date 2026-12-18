package it.smg.hu.projection;

import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

import it.smg.libs.common.Log;

/**
 * A test of the microphone that needs neither the phone nor the box: records
 * for a few seconds, measures what came in and plays it back, so the driver
 * hears what the Honda's microphone picks up and the statistics say how
 * loud it was (Impostazioni > Prove, and the Prove tab over the projection).
 *
 * It records through AudioInput itself, the object the phone's requests go
 * to: the same opening, the same voice mode, gain and echo canceller as
 * Siri and the calls get. What it tells is
 * therefore about them. Asked for the microphone meanwhile, the phone comes
 * first: the test gives way.
 *
 * On 17 December 2026 "Siri understands me" was answered in the car while
 * the microphone delivered perfect silence: "Hey Siri" had been heard by the
 * iPhone itself. A test that the phone cannot answer for was missing.
 */
public final class MicCheck {

    private static final String TAG = "MicCheck";

    /** How long it records. */
    public static final int RECORD_MS = 4000;
    /** Anything below this loudest sample is no voice: the microphone is not delivering (-66 dB). */
    public static final int SILENT_PEAK = 16;

    public interface Listener {
        int RECORDING = 0;
        int PLAYING = 1;
        int DONE = 2;

        /** On the test's thread; {@code result} only with DONE. */
        void onState(int state, Result result);
    }

    /** What a test found. */
    public static final class Result {
        /** The microphone opened and something was read. */
        public final boolean recorded;
        /** Why not, as the statistics word it ("mic BLOCKED", "mic failed"...); empty when recorded. */
        public final String failure;
        /** The loudest sample, 0 to 32767. */
        public final int peak;
        /** Root mean square of the samples. */
        public final double rms;
        /** What the Honda's voice mode did: "off", "ecnc ok", "ecnc failed"... */
        public final String voiceMode;
        public final int gainDb;
        public final int recordedMs;

        Result(boolean recorded, String failure, int peak, double rms, String voiceMode, int gainDb, int recordedMs) {
            this.recorded = recorded;
            this.failure = failure;
            this.peak = peak;
            this.rms = rms;
            this.voiceMode = voiceMode;
            this.gainDb = gainDb;
            this.recordedMs = recordedMs;
        }

        /** Recorded, and nothing but silence came. */
        public boolean silent() {
            return recorded && peak < SILENT_PEAK;
        }

        public int peakDb() {
            return decibels(peak);
        }

        public int rmsDb() {
            return decibels(rms);
        }

        /** "peak -14 dB rms -31 dB, 4.0 s, vr ecnc ok, gain 6 dB", "SILENT, ...", "not opened: mic BLOCKED". */
        public String describe() {
            if (!recorded) {
                return "not opened: " + failure;
            }
            return (silent() ? "SILENT" : "peak " + peakDb() + " dB rms " + rmsDb() + " dB") + ", "
                    + recordedMs / 100 / 10.0 + " s, vr " + voiceMode + ", gain " + gainDb + " dB";
        }
    }

    /** Whole decibels below full scale; -99 for nothing at all. */
    public static int decibels(double magnitude) {
        if (magnitude < 1) {
            return -99;
        }
        return (int) Math.round(20.0 * Math.log10(magnitude / 32768.0));
    }

    /** The loudest sample and the root mean square of little-endian 16-bit samples. */
    static double[] level(byte[] pcm, int length) {
        int peak = 0;
        double sum = 0;
        final int end = Math.min(length, pcm.length) & ~1;
        for (int i = 0; i < end; i += 2) {
            final int sample = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            final int magnitude = sample == Short.MIN_VALUE ? Short.MAX_VALUE : Math.abs(sample);
            if (magnitude > peak) {
                peak = magnitude;
            }
            sum += (double) sample * sample;
        }
        final int samples = end / 2;
        return new double[] {peak, samples > 0 ? Math.sqrt(sum / samples) : 0};
    }

    private static final AtomicBoolean running_ = new AtomicBoolean(false);
    /** The test's own input while it records, for the phone's request to find. */
    private static volatile AudioInput recording_;
    private static volatile boolean giveWay_;
    private static volatile Result last_;
    private static volatile long lastAtMs_;

    private MicCheck() {
    }

    public static boolean busy() {
        return running_.get();
    }

    /**
     * True when no recording can have the Honda's microphone until the head
     * unit restarts: an opening hung in its sound server, or was refused
     * because one that hung is still there (MicStats). For a screen to say
     * it before the driver finds out by not being heard.
     */
    public static boolean microphoneBlocked() {
        try {
            return MicStats.blocked();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The last test's result, null before any. */
    public static Result last() {
        return last_;
    }

    /** "mic test 22:41:07: peak -14 dB ...", or "mic test: none", for the results file. */
    public static String lastRun() {
        final Result last = last_;
        if (last == null) {
            return "mic test: none";
        }
        final java.text.SimpleDateFormat clock = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US);
        return "mic test " + clock.format(new java.util.Date(lastAtMs_)) + ": " + last.describe();
    }

    /**
     * The phone asks for the microphone ({@code session} is its input): a
     * test that is recording stops, and this returns once its recorder is
     * closed, or after a second.
     */
    static void giveWayTo(AudioInput session) {
        final AudioInput test = recording_;
        if (test == null || test == session) {
            return;
        }
        giveWay_ = true;
        final long deadline = SystemClock.uptimeMillis() + 1000;
        while (recording_ != null && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(20);
        }
        if (Log.isInfo()) Log.i(TAG, "the test gave way to the phone");
    }

    /**
     * Records RECORD_MS and plays it back on {@code playStreamType}. Returns
     * at once: false if a test is running already, or the phone has the
     * microphone.
     */
    public static boolean run(final int playStreamType, final Listener listener) {
        if (VoiceHold.microphoneOpen()) {
            return false;
        }
        if (!running_.compareAndSet(false, true)) {
            return false;
        }
        giveWay_ = false;
        final Thread thread = new Thread(() -> {
            Result result = new Result(false, "error", 0, 0, "", 0, 0);
            try {
                result = check(playStreamType, listener);
            } catch (Throwable e) {
                Log.e(TAG, "the test failed", e);
                result = new Result(false, e.getClass().getSimpleName(), 0, 0, "", 0, 0);
            } finally {
                recording_ = null;
                last_ = result;
                lastAtMs_ = System.currentTimeMillis();
                if (Log.isInfo()) Log.i(TAG, "mic test: " + result.describe());
                running_.set(false);
                tell(listener, Listener.DONE, result);
            }
        }, "ODA-MicCheck");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    private static void tell(Listener listener, int state, Result result) {
        if (listener == null) {
            return;
        }
        try {
            listener.onState(state, result);
        } catch (RuntimeException e) {
            Log.e(TAG, "listener", e);
        }
    }

    private static Result check(int playStreamType, Listener listener) throws Exception {
        // AudioInput's native half lives in the session's library, which the
        // application loads when it starts (Runtime's static initialiser);
        // made sure of here, by the class itself and not by a name in a string.
        Class.forName(it.smg.libs.aasdk.Runtime.class.getName());
        final AudioInput input = new AudioInput();
        final ByteArrayOutputStream sound = new ByteArrayOutputStream(64 * 1024);
        final int rate;
        final int channels;
        String voiceMode = "";
        int gainDb = 0;
        boolean started = false;
        try {
            rate = input.getSampleRate();
            channels = Math.max(1, input.getChannelCount());
            if (input.getSampleSize() != 16 || !input.open()) {
                return new Result(false, "settings", 0, 0, "", 0, 0);
            }
            recording_ = input;
            started = input.start();
            if (!started) {
                return new Result(false, MicStats.summary(), 0, 0, "", 0, 0);
            }
            voiceMode = MicStats.voiceMode();
            gainDb = input.gainDb();
            tell(listener, Listener.RECORDING, null);
            final ByteBuffer chunk = ByteBuffer.allocateDirect(Math.max(640, input.getBufferSize()));
            final byte[] copy = new byte[chunk.capacity()];
            final long until = SystemClock.uptimeMillis() + RECORD_MS;
            while (SystemClock.uptimeMillis() < until && !giveWay_) {
                chunk.clear();
                final int read = input.read(chunk);
                if (read <= 0) {
                    break;
                }
                chunk.position(0);
                chunk.get(copy, 0, read);
                sound.write(copy, 0, read);
            }
        } finally {
            try {
                input.stop();
            } finally {
                recording_ = null;
                input.delete();
            }
        }
        final byte[] pcm = sound.toByteArray();
        final double[] level = level(pcm, pcm.length);
        final int recordedMs = (int) (pcm.length * 1000L / Math.max(1, rate * channels * 2));
        final Result result = new Result(pcm.length > 0, pcm.length > 0 ? "" : "nothing read",
                (int) level[0], level[1], voiceMode, gainDb, recordedMs);
        if (pcm.length > 0 && !giveWay_ && !VoiceHold.microphoneOpen()) {
            tell(listener, Listener.PLAYING, null);
            play(pcm, rate, channels, playStreamType);
        }
        return result;
    }

    /** Plays the recording as a voice is played: a track on the voice's stream, written and left to play out. */
    private static void play(byte[] pcm, int rate, int channels, int streamType) {
        final AudioGate gate = AudioGate.app();
        if (gate.stuck()) {
            // The sound server does not answer: one more call would only wait in it.
            Log.e(TAG, "not played back: the sound server does not answer (" + gate.describe() + ")");
            return;
        }
        final int layout = channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        AudioTrack opened = null;
        final Object opening = gate.enter("mic test open");
        try {
            final int minBuffer = AudioTrack.getMinBufferSize(rate, layout, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuffer <= 0) {
                Log.e(TAG, "buffer " + minBuffer);
                return;
            }
            opened = new AudioTrack(streamType, rate, layout, AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * 3, AudioTrack.MODE_STREAM);
        } finally {
            gate.leave(opening);
        }
        final AudioTrack track = opened;
        boolean marked = false;
        LiveTracks.add(track);
        try {
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "track state " + track.getState() + " on stream " + streamType);
                return;
            }
            // On the Honda's interruption stream the head unit is told a
            // voice begins: marked until the track is closed (InterruptionMark).
            it.smg.hu.manager.Interruptions.onPlay(streamType);
            marked = true;
            final Object starting = gate.enter("mic test play");
            try {
                track.play();
            } finally {
                gate.leave(starting);
            }
            final int frameBytes = channels * 2;
            int offset = 0;
            // In pieces, so a phone that asks for the microphone is not kept waiting for the whole recording.
            final int piece = Math.max(frameBytes, rate / 10 * frameBytes);
            while (offset < pcm.length && !giveWay_) {
                final int written = track.write(pcm, offset, Math.min(piece, pcm.length - offset));
                if (written <= 0) {
                    break;
                }
                offset += written;
            }
            final long frames = offset / frameBytes;
            final long deadline = SystemClock.uptimeMillis() + 1500;
            while (!giveWay_ && (track.getPlaybackHeadPosition() & 0xFFFFFFFFL) < frames
                    && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(20);
            }
            track.stop();
        } finally {
            final Object closing = gate.enter("mic test close");
            try {
                track.release();
            } finally {
                gate.leave(closing);
                LiveTracks.remove(track);
                if (marked) {
                    it.smg.hu.manager.Interruptions.onClosed(streamType);
                }
            }
        }
    }
}
