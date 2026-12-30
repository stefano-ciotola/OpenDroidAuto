package it.smg.hu.projection;

import it.smg.hu.config.DriveTrace;

import it.smg.libs.aasdk.messenger.ChannelId;

public class SpeechAudioOutput extends VoiceAudioOutput {

    private final BoxGrant grant_ = new BoxGrant();
    // Only touched by serialized control hints.
    private boolean guidancePrepared_;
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
        if (active) hondaConnectManager_.onVoiceRequested("voice session");
        // A manual lead-in is an alternative to automatic preparation.
        if (active && settings_.audio.voiceLeadInMs() != 0) return;
        codec.prepareVoice(active, currentStreamType(), false);
    }

    @androidx.annotation.Keep
    @Override
    public void audioFocusHint(int request, int response) {
        grant_.observe(request, android.os.SystemClock.elapsedRealtime());
        DriveTrace.event("box audio focus request=" + request + " reply=" + response);
        if (hondaConnectManager_ == null) return;
        hondaConnectManager_.onBoxAudioFocus(request);
        final IAudioCodec codec = audioCodec_;
        if (codec == null || !hondaConnectManager_.usesHondaStreams()) return;
        if (request != BoxGrant.GUIDANCE) {
            // A replacement or release can cancel only an unused navigation hint.
            if (guidancePrepared_) codec.prepareVoice(false, currentStreamType(), true);
            guidancePrepared_ = false;
        } else if (BoxGrant.prepareGuidance(request, response, hondaConnectManager_.canRefreshBoxGrant(),
                VoiceHold.microphoneOpen(), settings_.audio.voiceLeadInMs())) {
            codec.prepareVoice(true, currentStreamType(), true);
            guidancePrepared_ = true;
        }
    }

    @androidx.annotation.Keep
    @Override
    public boolean allowAudioRefresh(int request) {
        if (hondaConnectManager_ == null || !it.smg.hu.manager.HondaPlatform.isAvailable()
                || !hondaConnectManager_.usesHondaStreams()) return false;
        boolean ready = hondaConnectManager_.canRefreshBoxGrant();
        boolean mic = VoiceHold.microphoneOpen();
        boolean retry = grant_.claim(request, android.os.SystemClock.elapsedRealtime(), ready, mic);
        if (DriveTrace.enabled()) DriveTrace.event("box grant check request=" + request + " ready=" + ready
                + " mic=" + mic + " refresh=" + retry + " reason=" + grant_.problem());
        return retry;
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
