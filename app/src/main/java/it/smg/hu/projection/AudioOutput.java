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

    protected volatile IAudioCodec audioCodec_;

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

    /** Called before each sound of the channel starts, with its stream; true when it is a voice the music makes room for. */
    protected boolean onSoundStarting(int streamType) {
        return false;
    }

    /** True for a voice on the driver's speaker: VoiceVolume's gain applies to this sound. */
    protected boolean appliesVoiceGain(int streamType) {
        return false;
    }

    /** True for the channel whose voice the steering wheel's volume keys adjust while it speaks. */
    protected boolean takesVolumeKeys() {
        return false;
    }

    /** Called when a sound of the channel ends (suspend) or the session does (stop). */
    protected void onSoundEnded() {
    }

    /** The music: lowered while a voice plays with it (VoiceDucking). */
    protected boolean followsDucking() {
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
        audioCodec_.followDucking(followsDucking());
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
            audioCodec_.streamType(streamType, fallbackStreamType(streamType));
            audioCodec_.padding(leadInMs(), holdMs());
            audioCodec_.reportVoice(onSoundStarting(streamType));
            final boolean voiceGain = appliesVoiceGain(streamType);
            audioCodec_.voiceGain(voiceGain, voiceGain && takesVolumeKeys());
            audioCodec_.start();
        }
    }

    @Keep
    @Override
    public void stop() {
        onSoundEnded();
        if (audioCodec_ != null) {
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
            audioCodec_.delete();
            audioCodec_ = null;
        }
        super.delete();
    }

    public abstract String tag();

}
