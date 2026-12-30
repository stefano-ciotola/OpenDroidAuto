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
 *
 * What the "fade" is (found on 17 December 2026 in the head unit's own
 * programs): when a track on the interruption starts, Android's AudioTrack
 * asks the Honda's interrupt sound service to switch the amplifier (volume
 * change, then channel change, each confirmed by the amplifier's processor)
 * and returns at once. What is played until the switch is done is not heard,
 * and nothing tells an application when it is done.
 *
 * While the microphone is open the hold does not run out: the phone is in a
 * conversation (Siri listens, then answers), and the answer should find the
 * channel still open however long the driver spoke.
 */
final class VoiceHold {

    /** The longest a hold is stretched for an open microphone, should that never close. */
    static final long MIC_EXTENDS_AT_MOST_MS = 90_000;

    /** The microphone is open (AudioInput): Siri is listening, or a call is on. */
    private static volatile boolean microphoneOpen_;

    static void microphone(boolean open) {
        microphoneOpen_ = open;
    }

    static boolean microphoneOpen() {
        return microphoneOpen_;
    }

    /** While holding: when the hold ends (uptime ms); 0 when not holding. */
    private long until_;
    /** When this hold began, for the limit on stretching it. */
    private long since_;

    // The box announced all 13 speech starts 991..1010 ms in advance
    // on 19 December. Do not indefinitely take the speaker on a lost start.
    static final int PREPARE_MS = 1800;
    // The TBox sent GAIN_NAVI about 200 ms before each of 46 speech starts.
    // Release the interruption promptly if the prompt never follows.
    static final int GUIDANCE_MS = 500;
    private boolean preparing_;
    private boolean guidance_;

    void prepare(long now) {
        prepare(now, false);
    }

    void prepare(long now, boolean guidance) {
        hold(now, guidance ? GUIDANCE_MS : PREPARE_MS);
        preparing_ = true;
        guidance_ = guidance;
    }

    void promoteToVoice(long now) {
        if (preparing_ && guidance_) prepare(now);
    }

    void endGuidance(long now) {
        if (guidance_) endPreparation(now);
    }

    void endPreparation(long now) {
        // STOP may arrive while a genuine sound is still draining.
        if (preparing_) until_ = Math.max(1L, now);
    }

    /** The phone stopped the channel: keep the track open on silence until now + holdMs. */
    void hold(long now, int holdMs) {
        until_ = now + Math.max(1, holdMs);
        since_ = now;
        preparing_ = false;
        guidance_ = false;
    }

    /**
     * The microphone is open at {@code now}: the hold, if one is on, lasts at
     * least holdMs from here. True if it was stretched.
     */
    boolean keepWhileListening(long now, int holdMs) {
        if (preparing_ || until_ == 0 || now - since_ >= MIC_EXTENDS_AT_MOST_MS) {
            return false;
        }
        final long until = now + Math.max(1, holdMs);
        if (until <= until_) {
            return false;
        }
        until_ = until;
        return true;
    }

    boolean holding() {
        return until_ != 0;
    }

    /** The phone started the channel again: true when a held track carries on. */
    boolean resume() {
        final boolean held = until_ != 0;
        cancel();
        return held;
    }

    /** True once, when the hold is over: the track can close. */
    boolean expired(long now) {
        if (until_ != 0 && now >= until_) {
            cancel();
            return true;
        }
        return false;
    }

    void cancel() {
        preparing_ = false;
        guidance_ = false;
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
