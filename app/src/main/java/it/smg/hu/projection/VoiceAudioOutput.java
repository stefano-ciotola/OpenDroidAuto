package it.smg.hu.projection;

import it.smg.hu.config.Settings;

/**
 * Speech and system sounds: on the Honda they play on the navigator
 * interruption, which opens with a fade that used to eat the first words.
 * Avanzate > Honda > "Silenzio prima della voce" adds a lead-in of silence
 * to a freshly opened channel and keeps it open on silence for
 * Settings.Audio.VOICE_HOLD_MS after each sound (VoiceHold); 0 is the old
 * behaviour.
 */
public abstract class VoiceAudioOutput extends AudioOutput {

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
}
