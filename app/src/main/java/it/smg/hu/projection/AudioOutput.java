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
            audioCodec_.padding(leadInMs(), holdMs());
            audioCodec_.start();
        }
    }

    @Keep
    @Override
    public void stop() {
        if (audioCodec_ != null) {
            audioCodec_.stop();
//            audioCodec_ = null;
        }
    }

    @Keep
    @Override
    public void suspend() {
        // The phone's stop indication, the end of one sound; stop() is the end of the session.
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
