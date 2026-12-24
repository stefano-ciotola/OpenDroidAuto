package it.smg.libs.aasdk.projection;

import androidx.annotation.Keep;

public abstract class AudioOutput implements IAudioOutput {

    protected int sampleRate_;
    protected int sampleSize_;
    protected int channelConfig_;

    public AudioOutput(){
        handle_ = nativeSetup();
    }

    @Keep
    @Override
    public int getSampleSize(){
        return sampleSize_;
    }

    @Keep
    @Override
    public int getChannelCount(){
        return channelConfig_;
    }

    @Keep
    @Override
    public int getSampleRate(){
        return sampleRate_;
    }

    @Override
    public void delete() {
        nativeDelete();
    }

    /** Optional voice-session hint before speech packets arrive. */
    @Keep
    public void voiceSession(boolean active) {}

    /** Control-channel request and response from AudioFocusType/AudioFocusState. */
    @Keep
    public void audioFocusHint(int request, int response) {}

    @Keep
    public boolean allowAudioRefresh(int request) { return false; }

    public abstract String tag();

    static {
        nativeInit();
    }

    private native long nativeSetup();
    private native void nativeDelete();
    private static native void nativeInit();

    @Keep
    private long handle_;
}
