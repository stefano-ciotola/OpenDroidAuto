package it.smg.hu.projection;

import it.smg.hu.config.DriveTrace;

import it.smg.libs.aasdk.messenger.ChannelId;

public class SpeechAudioOutput extends VoiceAudioOutput {

    private final BoxGrant grant_ = new BoxGrant();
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
        codec.prepareVoice(active, currentStreamType());
    }

    @androidx.annotation.Keep
    @Override
    public void audioFocusHint(int request, int response) {
        grant_.observe(request, android.os.SystemClock.elapsedRealtime());
        DriveTrace.event("box audio focus request=" + request + " reply=" + response);
        if (hondaConnectManager_ != null) hondaConnectManager_.onBoxAudioFocus(request);
    }

    @androidx.annotation.Keep
    @Override
    public boolean allowAudioRefresh(int request) {
        if (!it.smg.hu.BuildConfig.ROAD_AUDIO || !DriveTrace.enabled() || hondaConnectManager_ == null) return false;
        boolean ready = hondaConnectManager_.canRefreshBoxGrant();
        boolean mic = VoiceHold.microphoneOpen();
        boolean retry = grant_.claim(request, android.os.SystemClock.elapsedRealtime(), ready, mic);
        DriveTrace.event("box grant check request=" + request + " ready=" + ready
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
