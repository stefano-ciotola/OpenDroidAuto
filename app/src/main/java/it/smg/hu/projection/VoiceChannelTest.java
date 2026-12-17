package it.smg.hu.projection;

import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;

import it.smg.libs.common.Log;

/**
 * Beeps on the voice's channel, to hear how much of a sound's beginning the
 * Honda loses (Impostazioni > Prove, and the Prove tab over the projection):
 * four low beeps and then four high ones, one every quarter of a second, the
 * first as the track starts. The interruption is switched by the head unit's
 * amplifier a while after the track asks for it (VoiceHold): each low beep
 * that is not heard is a quarter of a second lost, and with enough silence
 * before them all four are there.
 *
 * Played exactly as AudioCodec plays a voice: a fresh track, the silence
 * first when asked, then the sound. The channel has to be closed when they
 * begin, or nothing is switched and nothing is measured: the test waits for
 * the stream to have had no track for QUIET_MS (a voice just heard keeps its
 * own for a while, and so did the beeps before these), and says in the log
 * when it could not.
 */
public final class VoiceChannelTest {

    private static final String TAG = "VoiceChannelTest";

    static final int RATE = 16000;
    static final int BEEPS = 8;
    static final int EVERY_MS = 250;
    static final int BEEP_MS = 90;
    /** Each beep fades in and out over this long, so it does not click. */
    static final int FADE_MS = 8;
    static final int LOW_HZ = 660;
    static final int HIGH_HZ = 1320;
    /** Silence after the last beep, so the channel does not close on it. */
    static final int TAIL_MS = 400;
    /** About -12 dBFS. */
    static final int LEVEL = 8000;
    /** The stream must have had no track for this long: the Honda has switched back. */
    static final long QUIET_MS = 2000;
    /** Waits no longer than this for it (a microphone left open keeps the voice's track). */
    static final long MAX_WAIT_MS = 8000;

    /** What the test is doing, for a screen that shows it; called on the test's thread. */
    public interface Listener {
        int WAITING = 0;
        int PLAYING = 1;
        int DONE = 2;

        void onState(int state);
    }

    private static final AtomicBoolean playing_ = new AtomicBoolean(false);
    /** The last beeps played, as the results file tells them; null for none yet. */
    private static volatile String last_;

    /** "beeps 20:31:05: silence 600 ms, channel closed (waited 0 ms)", or "beeps: none". */
    public static String lastRun() {
        final String last = last_;
        return last != null ? last : "beeps: none";
    }

    /** How one run reads: when (ms since 1970), with how much silence, and whether the channel was closed first. */
    static String describe(long atMs, int leadInMs, long waited, java.util.TimeZone zone) {
        final java.text.SimpleDateFormat clock = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US);
        clock.setTimeZone(zone != null ? zone : java.util.TimeZone.getDefault());
        return "beeps " + clock.format(new java.util.Date(atMs)) + ": silence " + leadInMs + " ms, "
                + (waited < 0 ? "channel still in use: not a measure" : "channel closed (waited " + waited + " ms)");
    }

    private VoiceChannelTest() {
    }

    /** The beeps alone, 16-bit mono PCM at RATE, little endian: BEEPS * EVERY_MS plus the tail. */
    static byte[] beeps() {
        final int every = RATE * EVERY_MS / 1000;
        final int length = RATE * BEEP_MS / 1000;
        final int fade = RATE * FADE_MS / 1000;
        final byte[] data = new byte[2 * (BEEPS * every + RATE * TAIL_MS / 1000)];
        for (int beep = 0; beep < BEEPS; beep++) {
            final int hz = beep < BEEPS / 2 ? LOW_HZ : HIGH_HZ;
            final int start = beep * every;
            for (int i = 0; i < length; i++) {
                double gain = 1;
                if (i < fade) {
                    gain = (double) i / fade;
                } else if (i >= length - fade) {
                    gain = (double) (length - 1 - i) / fade;
                }
                final int sample = (int) Math.round(LEVEL * gain * Math.sin(2 * Math.PI * hz * i / RATE));
                data[2 * (start + i)] = (byte) sample;
                data[2 * (start + i) + 1] = (byte) (sample >> 8);
            }
        }
        return data;
    }

    /** True from a tap until its beeps have ended. */
    public static boolean busy() {
        return playing_.get();
    }

    /**
     * Plays the beeps on {@code streamType}, after {@code leadInMs} of
     * silence. Returns at once: false if a test is still playing.
     */
    public static boolean play(final int streamType, final int leadInMs) {
        return play(streamType, leadInMs, null);
    }

    public static boolean play(final int streamType, final int leadInMs, final Listener listener) {
        if (!playing_.compareAndSet(false, true)) {
            return false;
        }
        final Thread thread = new Thread(() -> {
            try {
                final long waited = waitForQuiet(streamType, listener);
                tell(listener, Listener.PLAYING);
                playNow(streamType, Math.max(0, leadInMs), waited);
            } catch (Throwable e) {
                Log.e(TAG, "the test did not play", e);
            } finally {
                playing_.set(false);
                tell(listener, Listener.DONE);
            }
        }, "ODA-VoiceTest");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    private static void tell(Listener listener, int state) {
        if (listener == null) {
            return;
        }
        try {
            listener.onState(state);
        } catch (RuntimeException e) {
            Log.e(TAG, "listener", e);
        }
    }

    /**
     * Waits for the stream to have been without a track for QUIET_MS, at
     * most MAX_WAIT_MS. The ms waited; -1 when it gave up with the channel
     * still in use: the beeps then measure nothing.
     */
    private static long waitForQuiet(int streamType, Listener listener) {
        final StreamUse use = StreamUse.app();
        final long start = SystemClock.uptimeMillis();
        boolean told = false;
        while (true) {
            final long now = SystemClock.uptimeMillis();
            final long wait = use.waitFor(streamType, QUIET_MS, now);
            if (wait == 0) {
                return now - start;
            }
            if (now - start >= MAX_WAIT_MS) {
                return -1;
            }
            if (!told) {
                told = true;
                tell(listener, Listener.WAITING);
            }
            SystemClock.sleep(wait < 0 ? 100 : Math.min(100, wait));
        }
    }

    private static void playNow(int streamType, int leadInMs, long waited) {
        final int minBuffer = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            Log.e(TAG, "buffer " + minBuffer);
            return;
        }
        final AudioTrack track = new AudioTrack(streamType, RATE, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, minBuffer * 3, AudioTrack.MODE_STREAM);
        // Its own track counts too: the next beeps wait for this one's channel to close.
        StreamUse.app().opened(streamType);
        try {
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "track state " + track.getState() + " on stream " + streamType);
                return;
            }
            final byte[] beeps = beeps();
            last_ = describe(System.currentTimeMillis(), leadInMs, waited, null);
            if (Log.isInfo()) Log.i(TAG, last_ + ", stream " + streamType);
            track.play();
            long frames = 0;
            final int leadInBytes = VoiceHold.silenceBytes(leadInMs, RATE, 1, 16);
            if (leadInBytes > 0) {
                final int written = track.write(new byte[leadInBytes], 0, leadInBytes);
                frames += Math.max(0, written) / 2;
            }
            final int written = track.write(beeps, 0, beeps.length);
            frames += Math.max(0, written) / 2;
            // What is still in the track's buffer plays out before it closes.
            final long deadline = SystemClock.uptimeMillis() + 1500;
            while ((track.getPlaybackHeadPosition() & 0xFFFFFFFFL) < frames && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(20);
            }
            track.stop();
        } finally {
            try {
                track.release();
            } finally {
                StreamUse.app().closed(streamType, SystemClock.uptimeMillis());
            }
        }
    }
}
