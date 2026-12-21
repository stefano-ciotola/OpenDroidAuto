package it.smg.hu.projection;

import it.smg.hu.config.DriveTrace;

import it.smg.libs.aasdk.messenger.ChannelId;

public class SpeechAudioOutput extends VoiceAudioOutput {

    private static final String TAG = "SpeechAudioOutput";

    public SpeechAudioOutput(){
        super();

        channelConfig_ = settings_.audio.speechChannelCount();
        sampleSize_ = settings_.audio.speechSampleSize();
        sampleRate_ = settings_.audio.speechSampleRate();

        if (settings_.advanced.hondaIntegrationEnabled()){
            audioCodecStreamType_ = hondaConnectManager_.mediaAudioStream(ChannelId.SPEECH_AUDIO);
        }
    }

    @androidx.annotation.Keep
    @Override
    public void voiceSession(boolean active) {
        final IAudioCodec codec = audioCodec_;
        if (codec == null || hondaConnectManager_ == null || !hondaConnectManager_.usesHondaStreams()) return;
        if (DriveTrace.enabled()) DriveTrace.event("voice hint=" + active + " focus=" + hondaConnectManager_.hasAudioFocus()
                + " source=" + hondaConnectManager_.audioSourceAddress());
        if (active) hondaConnectManager_.onSpeechRequested();
        // A manual lead-in is an alternative to automatic preparation.
        if (active && settings_.audio.voiceLeadInMs() != 0) return;
        codec.prepareVoice(active, currentStreamType());
    }

    @Override
    protected boolean onSoundStarting(int streamType) {
        // Some boxes do not send a voice-session hint before speech.
        if (hondaConnectManager_ != null) hondaConnectManager_.onSpeechRequested();
        return super.onSoundStarting(streamType);
    }

    @Override
    protected boolean takesVolumeKeys() {
        // Siri and the navigator: the keys adjust them while they speak.
        return true;
    }

    @Override
    public String tag() {
        return TAG;
    }
}
