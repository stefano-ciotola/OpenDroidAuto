package it.smg.hu.projection;

import java.nio.ByteBuffer;

public interface IAudioCodec {
    void write(ByteBuffer buffer, long timestamp);
//    void write(byte[] buffer, long timestamp);
    void prepareVoice(boolean active, int streamType, boolean guidance);
    void start();
    /** The phone stopped the channel: as stop(), unless the codec holds the track open (VoiceHold). */
    void finish();
    /** The Android stream of the next freshly opened track, and where it opens if that one refuses it (-1: nowhere else). */
    void streamType(int streamType, int fallbackStreamType);
    /** Follow VoiceDucking: the music makes room for a voice playing with it. */
    void followDucking(boolean follow);
    /** This sound is a voice playing with the music: its audible packets keep the music low (VoiceDucking). */
    void reportVoice(boolean report);
    /**
     * A voice on the driver's speaker (the navigator interruption): VoiceVolume's
     * gain applies to it, and if it takes the volume keys its audible packets
     * give the steering wheel's volume keys to it for a while.
     */
    void voiceGain(boolean applies, boolean takesVolumeKeys);
    /** Lead-in of silence and hold for the next start, ms; 0 and 0 for none. */
    void padding(int leadInMs, int holdMs);
    void stop();
    void delete();
}
