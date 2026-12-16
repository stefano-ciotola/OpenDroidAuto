package it.smg.hu.projection;

import java.nio.ByteBuffer;

public interface IAudioCodec {
    void write(ByteBuffer buffer, long timestamp);
//    void write(byte[] buffer, long timestamp);
    void start();
    /** The phone stopped the channel: as stop(), unless the codec holds the track open (VoiceHold). */
    void finish();
    /** The Android stream of the next freshly opened track, and where it opens if that one refuses it (-1: nowhere else). */
    void streamType(int streamType, int fallbackStreamType);
    /** The music's codec: it mixes in the voice (VoiceMix) and lowers the music meanwhile (VoiceDucking). */
    void mixesVoice(boolean mixes);
    /** A voice on the driver's speaker: its own gain applies (VoiceVolume). */
    void appliesVoiceGain(boolean applies);
    /** Lead-in of silence and hold for the next start, ms; 0 and 0 for none. */
    void padding(int leadInMs, int holdMs);
    void stop();
    void delete();
}
