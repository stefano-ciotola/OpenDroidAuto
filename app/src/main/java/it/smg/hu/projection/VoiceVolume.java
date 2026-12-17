package it.smg.hu.projection;

/**
 * The volume of Siri and the navigator on the driver's speaker (the
 * navigator interruption, VoiceRoute): the head unit plays it at a level of
 * its own that the volume keys do not change. JazzPlay applies its own gain
 * to that voice, from Avanzate > Honda or from the steering wheel: while
 * such a voice is heard, and for KEY_WINDOW_MS after, the volume keys move it
 * by STEP_DB instead of the head unit's volume (InputDevice). Above 0 dB a
 * soft limiter keeps the loudest moments from clipping.
 */
final class VoiceVolume {

    static final int STEP_DB = 1;
    static final int MIN_DB = -12;
    static final int MAX_DB = 12;
    static final long KEY_WINDOW_MS = 4000L;
    /** Up to here the gained voice passes as it is; above, it is squeezed into what is left. */
    static final int KNEE = 24000;
    private static final int ROOM = Short.MAX_VALUE - KNEE;

    private static final VoiceVolume APP = new VoiceVolume();

    private volatile int gainDb_;
    private volatile float gain_ = 1f;
    /** The last audible packet of that voice (or volume key given to it). */
    private long heardAt_ = Long.MIN_VALUE / 2;

    static VoiceVolume app() {
        return APP;
    }

    static int clampDb(int db) {
        return Math.max(MIN_DB, Math.min(MAX_DB, db));
    }

    /** The setting's value (Settings.Audio.voiceGainDb), read at each sound. */
    void setGainDb(int db) {
        final int clamped = clampDb(db);
        gainDb_ = clamped;
        gain_ = (float) Math.pow(10.0, clamped / 20.0);
    }

    int gainDb() {
        return gainDb_;
    }

    /** The voice's gain now, 1 for 0 dB. */
    float gain() {
        return gain_;
    }

    /**
     * An audible packet of Siri or the navigator on the driver's speaker. Only
     * sound counts, not the phone's start and stop: a channel left started on
     * silence must not keep the keys from the head unit.
     */
    synchronized void voiceHeard(long now) {
        heardAt_ = Math.max(heardAt_, now);
    }

    /**
     * A volume key: while the voice is heard on the driver's speaker, or up to
     * KEY_WINDOW_MS after, it moves the voice's gain and the new dB come back
     * (the caller stores them); otherwise null, and the key goes to the head unit.
     */
    synchronized Integer onVolumeKey(boolean up, long now) {
        if (now - heardAt_ >= KEY_WINDOW_MS) {
            return null;
        }
        // Each press counts as hearing it again, so a few in a row stay with the voice.
        heardAt_ = Math.max(heardAt_, now);
        setGainDb(gainDb_ + (up ? STEP_DB : -STEP_DB));
        return gainDb_;
    }

    /** Applies gain to 16-bit little-endian samples in place; 1 leaves them as they are. */
    static void apply(byte[] pcm, int length, float gain) {
        if (gain == 1f) {
            return;
        }
        // Q12: up to 4 times (+12 dB), the product stays inside an int.
        final int g = Math.max(0, Math.min(4 << 12, Math.round(gain * 4096f)));
        for (int i = 0; i + 1 < length; i += 2) {
            final int sample = limit(((pcm[i] & 0xff) | (pcm[i + 1] << 8)) * g >> 12);
            pcm[i] = (byte) sample;
            pcm[i + 1] = (byte) (sample >> 8);
        }
    }

    /** Soft knee: continuous, rising, never past full scale. */
    static int limit(int value) {
        final int magnitude = value < 0 ? -value : value;
        if (magnitude <= KNEE) {
            return value;
        }
        final int over = magnitude - KNEE;
        final int out = KNEE + (int) ((long) over * ROOM / (over + ROOM));
        return value < 0 ? -out : out;
    }
}
