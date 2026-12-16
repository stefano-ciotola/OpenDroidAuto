package it.smg.hu.projection;

import android.os.SystemClock;

import androidx.annotation.Keep;

import java.nio.ByteBuffer;

import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;

/**
 * Speech and system sounds (Siri, the navigator). Where they play is chosen
 * at each sound (VoiceRoute):
 * - with Avanzate > Honda > "Voce su tutte le casse" (on by default), while
 *   the head unit plays our source, they are mixed into the music's own
 *   track (VoiceMix): every speaker, the music's volume, the music lowered
 *   meanwhile (VoiceDucking). A track of their own on the music's stream
 *   stayed silent in the car;
 * - otherwise on the navigator interruption, the driver's speaker, at the
 *   gain set in Avanzate > Honda or with the steering wheel's volume keys
 *   while they speak (VoiceVolume).
 *
 * On the interruption, which opens with a fade that used to eat the first
 * words, "Silenzio prima della voce" adds a lead-in of silence to a freshly
 * opened channel and keeps it open on silence for Settings.Audio.VOICE_HOLD_MS
 * after each sound (VoiceHold); 0 is the old behaviour.
 */
public abstract class VoiceAudioOutput extends AudioOutput {

    /** This output's sound keeps the music low now (VoiceDucking). */
    private boolean ducking_;
    /** This output's sound goes into the music's track (VoiceMix). */
    private volatile boolean mixing_;
    /** This output's sound is on the driver's speaker (VoiceVolume). */
    private boolean onInterruption_;

    @Override
    protected int leadInMs() {
        return settings_.audio.voiceLeadInMs();
    }

    @Override
    protected int holdMs() {
        return leadInMs() > 0 ? Settings.Audio.VOICE_HOLD_MS : 0;
    }

    @Override
    protected int queueCapacity() {
        // Packets wait during the lead-in: room for a few seconds of them.
        return 256;
    }

    @Override
    protected int currentStreamType() {
        final HondaConnectManager honda = hondaConnectManager_;
        if (honda == null) {
            return audioCodecStreamType_;
        }
        final boolean hondaStreams = honda.usesHondaStreams();
        // The mix needs the music's track: the session's media channel.
        final boolean musicHeard = hondaStreams && VoiceMix.app().hasMusic()
                && VoiceRoute.musicHeard(honda.audioSourceAddress(), settings_.advanced.modeMgrAudioVideoIdx(),
                        honda.hasAudioFocus(), honda.headUnitAudioInterrupted());
        return VoiceRoute.streamType(hondaStreams, settings_.audio.voiceAllSpeakers(), musicHeard);
    }

    @Override
    protected int fallbackStreamType(int streamType) {
        return VoiceRoute.fallback(streamType);
    }

    @Override
    protected boolean playsOwnTrack(int streamType) {
        return !VoiceRoute.withMusic(streamType);
    }

    @Override
    protected synchronized boolean appliesVoiceGain(int streamType) {
        return onInterruption_;
    }

    @Override
    protected synchronized void onSoundStarting(int streamType) {
        final long now = SystemClock.uptimeMillis();
        final boolean withMusic = VoiceRoute.withMusic(streamType);
        final HondaConnectManager honda = hondaConnectManager_;
        final boolean hondaStreams = honda != null && honda.usesHondaStreams();
        if (hondaStreams) {
            AudioStats.onVoiceRoute(tag(), withMusic);
        }
        endSoundLocked(now);
        if (withMusic) {
            ducking_ = true;
            VoiceDucking.app().voiceStarted(now);
            mixing_ = true;
            VoiceMix.app().voiceStarted(tag(), getSampleRate(), getChannelCount(), now);
        } else if (hondaStreams) {
            onInterruption_ = true;
            VoiceVolume.app().setGainDb(settings_.audio.voiceGainDb());
            VoiceVolume.app().interruptVoiceStarted(now);
        }
    }

    @Override
    protected synchronized void onSoundEnded() {
        endSoundLocked(SystemClock.uptimeMillis());
    }

    private void endSoundLocked(long now) {
        if (ducking_) {
            ducking_ = false;
            VoiceDucking.app().voiceStopped(now);
        }
        if (mixing_) {
            mixing_ = false;
            VoiceMix.app().voiceStopped(tag(), now);
        }
        if (onInterruption_) {
            onInterruption_ = false;
            VoiceVolume.app().interruptVoiceStopped(now);
        }
    }

    @Keep
    @Override
    public void write(long timestamp, ByteBuffer buffer) {
        if (!mixing_) {
            super.write(timestamp, buffer);
            return;
        }
        final ByteBuffer source = buffer.slice();
        final int size = source.remaining();
        if (size <= 0) {
            return;
        }
        final byte[] data = new byte[size];
        source.get(data);
        final long now = SystemClock.uptimeMillis();
        VoiceMix.app().write(tag(), data, now);
        if (AudioStats.onPacket(tag(), data, false) >= VoiceDucking.AUDIBLE_PEAK) {
            VoiceDucking.app().voiceHeard(now);
        }
    }

    @Keep
    @Override
    public void stop() {
        super.stop();
        VoiceMix.app().forget(tag());
    }
}
