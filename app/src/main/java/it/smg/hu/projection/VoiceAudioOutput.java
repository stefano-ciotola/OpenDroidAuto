package it.smg.hu.projection;

import android.os.SystemClock;

import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;

/**
 * Speech and system sounds (Siri, the navigator). Where they play is chosen
 * at each sound (VoiceRoute): with Avanzate > Honda > "Voce su tutte le
 * casse" (on by default) on the music's channel, every speaker, while the
 * head unit plays our source, the music lowered meanwhile (VoiceDucking);
 * otherwise on the navigator interruption, the driver's speaker.
 *
 * On the interruption, which opens with a fade that used to eat the first
 * words, "Silenzio prima della voce" adds a lead-in of silence to a freshly
 * opened channel and keeps it open on silence for Settings.Audio.VOICE_HOLD_MS
 * after each sound (VoiceHold); 0 is the old behaviour.
 */
public abstract class VoiceAudioOutput extends AudioOutput {

    /** This output's sound keeps the music low now (VoiceDucking). */
    private boolean ducking_;

    @Override
    protected int leadInMs() {
        return settings_.audio.voiceLeadInMs();
    }

    @Override
    protected int holdMs() {
        return leadInMs() > 0 ? Settings.Audio.VOICE_HOLD_MS : 0;
    }

    @Override
    protected int queueCapacity() {
        // Packets wait during the lead-in: room for a few seconds of them.
        return 256;
    }

    @Override
    protected int currentStreamType() {
        final HondaConnectManager honda = hondaConnectManager_;
        if (honda == null) {
            return audioCodecStreamType_;
        }
        // Always the navigator interruption on the Honda: a voice track on the
        // music's stream stayed silent in the car, and keeping the music's own
        // track open for the voice left the music silent too. "Voce su tutte
        // le casse" is off until a way that works on the Honda is found.
        return VoiceRoute.streamType(honda.usesHondaStreams(), false, false);
    }

    @Override
    protected int fallbackStreamType(int streamType) {
        return VoiceRoute.fallback(streamType);
    }

    @Override
    protected boolean appliesVoiceGain(int streamType) {
        final HondaConnectManager honda = hondaConnectManager_;
        return honda != null && honda.usesHondaStreams() && !VoiceRoute.withMusic(streamType);
    }

    @Override
    protected synchronized boolean onSoundStarting(int streamType) {
        // The gain set in Avanzate > Honda or with the steering wheel's keys.
        VoiceVolume.app().setGainDb(settings_.audio.voiceGainDb());
        final boolean withMusic = VoiceRoute.withMusic(streamType);
        final HondaConnectManager honda = hondaConnectManager_;
        if (honda != null && honda.usesHondaStreams()) {
            // The box can deliver a prompt as SYSTEM without a SPEECH start
            // or VoiceSession. Check the source, without opening a second track.
            honda.onVoiceRequested(tag());
            AudioStats.onVoiceRoute(tag(), withMusic);
        }
        if (withMusic != ducking_) {
            ducking_ = withMusic;
            if (withMusic) {
                VoiceDucking.app().voiceStarted(SystemClock.uptimeMillis());
            } else {
                VoiceDucking.app().voiceStopped(SystemClock.uptimeMillis());
            }
        }
        return withMusic;
    }

    @Override
    protected synchronized void onSoundEnded() {
        if (ducking_) {
            ducking_ = false;
            VoiceDucking.app().voiceStopped(SystemClock.uptimeMillis());
        }
    }
}
