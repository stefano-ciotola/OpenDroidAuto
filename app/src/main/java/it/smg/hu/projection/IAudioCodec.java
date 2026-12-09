package it.smg.hu.projection;

import java.nio.ByteBuffer;

public interface IAudioCodec {
    void write(ByteBuffer buffer, long timestamp);
//    void write(byte[] buffer, long timestamp);
    void start();
    /** The phone stopped the channel: as stop(), unless the codec holds the track open (VoiceHold). */
    void finish();
    /** Lead-in of silence and hold for the next start, ms; 0 and 0 for none. */
    void padding(int leadInMs, int holdMs);
    void stop();
    void delete();
}
