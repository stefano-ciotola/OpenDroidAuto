package it.smg.hu.projection;

/**
 * The voice channels (Siri, the navigator, system sounds) play on the Honda's
 * navigator interruption, which the head unit opens with a fade each time a
 * sound starts: the first half second or so was lost ("vuoi dire?" for "Cosa
 * vuoi dire?"). Two remedies, tried in the car (Avanzate > Honda):
 * a lead-in of silence before the first sound of a freshly opened channel,
 * so the fade passes on silence, and a hold: after the phone stops the
 * channel the track stays open on silence for a while, so a sound that
 * follows soon finds the channel open and needs no lead-in. The timing,
 * without the AudioTrack; AudioCodec does the playing.
 */
final class VoiceHold {

    /** While holding: when the hold ends (uptime ms); 0 when not holding. */
    private long until_;

    /** The phone stopped the channel: keep the track open on silence until now + holdMs. */
    void hold(long now, int holdMs) {
        until_ = now + Math.max(1, holdMs);
    }

    boolean holding() {
        return until_ != 0;
    }

    /** The phone started the channel again: true when a held track carries on. */
    boolean resume() {
        final boolean held = until_ != 0;
        until_ = 0;
        return held;
    }

    /** True once, when the hold is over: the track can close. */
    boolean expired(long now) {
        if (until_ != 0 && now >= until_) {
            until_ = 0;
            return true;
        }
        return false;
    }

    void cancel() {
        until_ = 0;
    }

    /** Bytes of PCM silence lasting ms, whole frames. */
    static int silenceBytes(int ms, int sampleRate, int channels, int bits) {
        if (ms <= 0 || sampleRate <= 0 || channels <= 0) {
            return 0;
        }
        final int frameBytes = channels * Math.max(1, bits / 8);
        final long frames = (long) sampleRate * ms / 1000L;
        return (int) (frames * frameBytes);
    }
}
