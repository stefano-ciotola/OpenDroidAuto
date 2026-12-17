package it.smg.hu.projection;

import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;

import it.smg.libs.common.Log;

/**
 * Beeps on the voice's channel, to hear how much of a sound's beginning the
 * Honda loses (Avanzate > Honda): four low beeps and then four high ones, one
 * every quarter of a second, the first as the track starts. The interruption
 * is switched by the head unit's amplifier a while after the track asks for
 * it (VoiceHold): each low beep that is not heard is a quarter of a second
 * lost, and with enough silence before them all four are there.
 *
 * Played exactly as AudioCodec plays a voice: a fresh track, the silence
 * first when asked, then the sound.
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

    private static final AtomicBoolean playing_ = new AtomicBoolean(false);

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

    /**
     * Plays the beeps on {@code streamType}, after {@code leadInMs} of
     * silence. Returns at once: false if a test is still playing.
     */
    public static boolean play(final int streamType, final int leadInMs) {
        if (!playing_.compareAndSet(false, true)) {
            return false;
        }
        final Thread thread = new Thread(() -> {
            try {
                playNow(streamType, Math.max(0, leadInMs));
            } catch (Throwable e) {
                Log.e(TAG, "the test did not play", e);
            } finally {
                playing_.set(false);
            }
        }, "ODA-VoiceTest");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    private static void playNow(int streamType, int leadInMs) {
        final int minBuffer = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            Log.e(TAG, "buffer " + minBuffer);
            return;
        }
        final AudioTrack track = new AudioTrack(streamType, RATE, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, minBuffer * 3, AudioTrack.MODE_STREAM);
        try {
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "track state " + track.getState() + " on stream " + streamType);
                return;
            }
            final byte[] beeps = beeps();
            if (Log.isInfo()) Log.i(TAG, "beeps on stream " + streamType + " after " + leadInMs + " ms of silence");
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
            track.release();
        }
    }
}
