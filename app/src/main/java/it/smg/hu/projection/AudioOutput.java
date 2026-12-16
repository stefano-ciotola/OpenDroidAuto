package it.smg.hu.projection;

import android.media.AudioTrack;

import androidx.annotation.Keep;

import java.nio.ByteBuffer;

import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.libs.common.Log;


public abstract class AudioOutput extends it.smg.libs.aasdk.projection.AudioOutput {

    protected Settings settings_;
    protected int audioCodecStreamType_;
    protected HondaConnectManager hondaConnectManager_;

    private IAudioCodec audioCodec_;

    public AudioOutput(){
        settings_ = Settings.instance();
        if (settings_.advanced.hondaIntegrationEnabled()) {
            hondaConnectManager_ = HondaConnectManager.instance();
        }

        audioCodecStreamType_ = AudioTrack.MODE_STREAM;
    }

    /** Silence before the first sound of a freshly opened channel, ms (VoiceHold); none for music. */
    protected int leadInMs() {
        return 0;
    }

    /** How long the channel stays open on silence after the phone stops it, ms (VoiceHold); none for music. */
    protected int holdMs() {
        return 0;
    }

    /** The stream of this sound: the one chosen when the session started, unless the output chooses at each sound. */
    protected int currentStreamType() {
        return audioCodecStreamType_;
    }

    /** Where this sound's track opens if its stream refuses it; -1: nowhere else. */
    protected int fallbackStreamType(int streamType) {
        return -1;
    }

    /** Called before each sound of the channel starts, with its stream. */
    protected void onSoundStarting(int streamType) {
    }

    /** False when this sound goes into the music's track instead of a track of its own (VoiceMix). */
    protected boolean playsOwnTrack(int streamType) {
        return true;
    }

    /** True for a voice on the driver's speaker: VoiceVolume's gain applies. */
    protected boolean appliesVoiceGain(int streamType) {
        return false;
    }

    /** The codec of this channel was made (open) or is going (stop, delete). */
    protected void onCodecOpened(IAudioCodec codec) {
    }

    protected void onCodecClosing(IAudioCodec codec) {
    }

    /** Called when a sound of the channel ends (suspend) or the session does (stop). */
    protected void onSoundEnded() {
    }

    /** The music: the voice is mixed into its track, the music lowered meanwhile (VoiceMix, VoiceDucking). */
    protected boolean mixesVoice() {
        return false;
    }

    /** Packets queued before the oldest goes. */
    protected int queueCapacity() {
        return AudioCodec.DEFAULT_QUEUE;
    }

    @Keep
    @Override
    public boolean open() {
        if (Log.isInfo()) Log.i(tag(), "Create Android Audio codec");
        audioCodec_ = new AudioCodec(tag(), audioCodecStreamType_, getSampleRate(), getChannelCount(), getSampleSize(),
                queueCapacity());
        audioCodec_.mixesVoice(mixesVoice());
        onCodecOpened(audioCodec_);
        return true;
    }

    @Keep
    @Override
    public void write(long timestamp, ByteBuffer buffer) {
        audioCodec_.write(buffer, timestamp);
    }

    @Keep
    @Override
    public void start() {
        if (audioCodec_ != null) {
            // Read at each start, so a change in the settings counts from the next sound.
            final int streamType = currentStreamType();
            onSoundStarting(streamType);
            if (!playsOwnTrack(streamType)) {
                // Mixed into the music's track: a track of this channel's
                // own, held open on silence, would only hold the interruption.
                audioCodec_.stop();
                AudioStats.onStart(tag());
                return;
            }
            audioCodec_.streamType(streamType, fallbackStreamType(streamType));
            audioCodec_.padding(leadInMs(), holdMs());
            audioCodec_.appliesVoiceGain(appliesVoiceGain(streamType));
            audioCodec_.start();
        }
    }

    @Keep
    @Override
    public void stop() {
        onSoundEnded();
        if (audioCodec_ != null) {
            onCodecClosing(audioCodec_);
            audioCodec_.stop();
//            audioCodec_ = null;
        }
    }

    @Keep
    @Override
    public void suspend() {
        // The phone's stop indication, the end of one sound; stop() is the end of the session.
        onSoundEnded();
        if (audioCodec_ != null) {
            audioCodec_.finish();
        }
    }

    @Override
    public void delete() {
        if (audioCodec_ != null){
            onCodecClosing(audioCodec_);
            audioCodec_.delete();
            audioCodec_ = null;
        }
        super.delete();
    }

    public abstract String tag();

}
