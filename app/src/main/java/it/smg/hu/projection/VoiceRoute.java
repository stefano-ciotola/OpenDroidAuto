package it.smg.hu.projection;

import android.media.AudioTrack;

import it.smg.hu.manager.HondaConnectManager.AudioStreamType;

/**
 * Where Siri, the navigator and system sounds play on the Honda, chosen at
 * each sound. The navigator interruption (ADA_INTERRUPT_NAVI) mixes left and
 * right into a single output (asound.conf, music_interrupt: ttable 0.0 and
 * 1.0 to channel 0), the driver's front speaker, at a level the volume keys
 * do not change, and it opens with a fade. Avanzate > Honda > "Voce su tutte
 * le casse" (on by default) plays them with the music instead (ADA_NORMAL):
 * every speaker, the music's volume, no fade; VoiceDucking lowers the music
 * meanwhile. That channel is heard only while the head unit plays the
 * projection's source, so otherwise (the radio on, a call, the head unit's
 * own voice commands) they stay on the interruption, which plays over it.
 */
final class VoiceRoute {

    private VoiceRoute() {
    }

    /**
     * hondaStreams: the projection uses the Honda's own streams (a
     * preinstalled app); musicHeard: the head unit plays the projection's
     * music channel now (musicHeard below).
     */
    static int streamType(boolean hondaStreams, boolean allSpeakers, boolean musicHeard) {
        if (!hondaStreams) {
            return AudioTrack.MODE_STREAM;
        }
        return allSpeakers && musicHeard ? AudioStreamType.ADA_NORMAL : AudioStreamType.ADA_INTERRUPT_NAVI;
    }

    /**
     * Whether the head unit plays the projection's music channel: the mode
     * manager gave the projection the audio, the head unit's source is the
     * projection's (sourceAddress; -1 while the head unit has not said) and
     * nothing of the head unit's own has the audio (its Siri, voice commands,
     * a call, a traffic announcement). Both, because the projection's address
     * (197) is also the head unit's own Bluetooth audio, and the grant is not
     * always taken back when the source moves on. In doubt: the interruption,
     * heard as before.
     */
    static boolean musicHeard(int sourceAddress, int ourAddress, boolean hasAudioFocus, boolean interrupted) {
        return hasAudioFocus && !interrupted && (sourceAddress < 0 || sourceAddress == ourAddress);
    }

    /** If the music's channel refuses a voice track, the sound goes on the interruption as before; -1: nowhere else. */
    static int fallback(int streamType) {
        return withMusic(streamType) ? AudioStreamType.ADA_INTERRUPT_NAVI : -1;
    }

    /** True when a voice sound on this stream plays with the music, which then has to make room. */
    static boolean withMusic(int streamType) {
        return streamType == AudioStreamType.ADA_NORMAL;
    }
}
