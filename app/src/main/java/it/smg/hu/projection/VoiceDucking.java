package it.smg.hu.projection;

/**
 * Lowers the music while a voice sound (Siri, the navigator) plays on the
 * music's own channel (VoiceRoute): on the navigator interruption the head
 * unit did it, there it is up to us. The music goes down when the phone
 * starts the voice, a moment before its words, and comes back RELEASE_MS
 * after it stops, so it does not jump up between two prompts. A voice
 * channel left open on silence for QUIET_MS gives the music back too: the
 * music never stays low on a voice nobody hears. The music's AudioCodec
 * asks for the gain as it plays and moves to it with ramp().
 */
final class VoiceDucking {

    /** The music while a voice speaks: about -10 dB. */
    static final float DUCKED_GAIN = 0.3f;
    static final long RELEASE_MS = 600L;
    static final long QUIET_MS = 2500L;
    /** A packet peak from this up (16-bit) is a voice speaking: about -50 dBFS. */
    static final int AUDIBLE_PEAK = 100;
    /** Gain per ms: down in about 140 ms, back up in about 350 ms. */
    static final float DOWN_PER_MS = 0.005f;
    static final float UP_PER_MS = 0.002f;

    private static final VoiceDucking APP = new VoiceDucking();

    private int active_;
    private long heardAt_ = Long.MIN_VALUE / 2;
    private long lowUntil_ = Long.MIN_VALUE / 2;

    static VoiceDucking app() {
        return APP;
    }

    /** PCM16 little endian. Stop as soon as the packet crosses the voice threshold. */
    static boolean audible(byte[] data) {
        for (int i = 0; i + 1 < data.length; i += 2) {
            int sample = (data[i] & 255) | (data[i + 1] << 8);
            if (sample >= AUDIBLE_PEAK || sample <= -AUDIBLE_PEAK) return true;
        }
        return false;
    }

    /** A voice sound starts on the music's channel. */
    synchronized void voiceStarted(long now) {
        active_++;
        heardAt_ = now;
    }

    /** An audible packet of such a voice arrived. */
    synchronized void voiceHeard(long now) {
        heardAt_ = now;
        if (active_ == 0) {
            lowUntil_ = Math.max(lowUntil_, now + RELEASE_MS);
        }
    }

    /** Such a voice sound ended (the phone stopped it, or the session ended). */
    synchronized void voiceStopped(long now) {
        if (active_ <= 0) {
            return;
        }
        active_--;
        if (active_ == 0 && now - heardAt_ < QUIET_MS) {
            lowUntil_ = Math.max(lowUntil_, now + RELEASE_MS);
        }
    }

    /** The music's gain now: DUCKED_GAIN or 1. */
    synchronized float gain(long now) {
        if (active_ > 0 && now - heardAt_ < QUIET_MS) {
            return DUCKED_GAIN;
        }
        return now < lowUntil_ ? DUCKED_GAIN : 1f;
    }

    /** One step from gain towards target after elapsedMs: no click, no wait. */
    static float ramp(float gain, float target, long elapsedMs) {
        final long elapsed = Math.max(0L, elapsedMs);
        if (gain > target) {
            return Math.max(target, gain - elapsed * DOWN_PER_MS);
        }
        if (gain < target) {
            return Math.min(target, gain + elapsed * UP_PER_MS);
        }
        return gain;
    }
}
