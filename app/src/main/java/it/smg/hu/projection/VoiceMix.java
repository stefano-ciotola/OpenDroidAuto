package it.smg.hu.projection;

import java.util.ArrayList;
import java.util.List;

/**
 * Siri and the navigator mixed into the music's own track: "Voce su tutte
 * le casse" (VoiceRoute). A second track on the music's stream stayed
 * silent in the car, so the voice no longer opens one. The voice outputs
 * hand their samples here; the music's AudioCodec adds them to the music it
 * writes, lowered meanwhile (VoiceDucking), and writes them alone, in
 * pieces, when no music comes. With the music channel stopped, the voice
 * opens the music's track itself (MusicTrack.keepOpenForVoice) and lets it
 * close RELEASE_MS after the voice.
 *
 * Each voice channel (speech, system) is a Source: its 16-bit samples wait
 * in a ring and are brought to the music's rate and channels with linear
 * interpolation (16 kHz mono to 48 kHz stereo: three output frames per
 * input frame). A source starts once START_MS of it is waiting, so the
 * gaps between its packets do not break it up; more than MAX_MS waiting and
 * the oldest goes.
 */
final class VoiceMix {

    /** The music's AudioCodec, as far as the voice needs it. */
    interface MusicTrack {
        /** Opens the music's track for the voice if the music is not playing, or keeps it open. */
        void keepOpenForVoice();
    }

    static final int START_MS = 80;
    static final int MAX_MS = 600;
    static final long RELEASE_MS = 600L;

    private static final int Q15_ONE = 1 << 15;
    private static final VoiceMix APP = new VoiceMix();

    static VoiceMix app() {
        return APP;
    }

    private static final class Source {
        final String name;
        final int rate;
        final int channels;
        /** Interleaved samples, frames from head on. */
        final short[] ring;
        int head;
        int frames;
        /** Position of the next output frame from the first waiting frame, Q16. */
        int pos;
        boolean active;
        boolean flowing;

        Source(String name, int rate, int channels) {
            this.name = name;
            this.rate = rate;
            this.channels = channels;
            ring = new short[Math.max(2, rate * MAX_MS / 1000) * channels];
        }

        int capacity() {
            return ring.length / channels;
        }

        int sample(int frame, int channel) {
            return ring[(head + frame * channels + channel) % ring.length];
        }

        void drop(int count) {
            final int n = Math.min(count, frames);
            head = (head + n * channels) % ring.length;
            frames -= n;
        }

        /** Little-endian 16-bit samples, whole frames. */
        void append(byte[] pcm, int length) {
            final int incoming = length / (2 * channels);
            if (incoming <= 0) {
                return;
            }
            int skip = 0;
            if (incoming > capacity()) {
                skip = incoming - capacity();
            }
            final int keep = incoming - skip;
            if (frames + keep > capacity()) {
                drop(frames + keep - capacity());
            }
            int at = (head + frames * channels) % ring.length;
            int byteIndex = skip * channels * 2;
            final int samples = keep * channels;
            for (int i = 0; i < samples; i++) {
                ring[at] = (short) ((pcm[byteIndex] & 0xff) | (pcm[byteIndex + 1] << 8));
                byteIndex += 2;
                at++;
                if (at == ring.length) {
                    at = 0;
                }
            }
            frames += keep;
        }

        /** Enough waiting to start without breaking up, or the sound is over and the rest goes out. */
        boolean canStart() {
            return frames * 1000L >= (long) START_MS * rate || (!active && frames > 1);
        }
    }

    private final List<Source> sources_ = new ArrayList<>();
    private MusicTrack music_;
    private long lastVoiceAt_ = Long.MIN_VALUE / 2;

    synchronized void attachMusic(MusicTrack music) {
        music_ = music;
    }

    synchronized void detachMusic(MusicTrack music) {
        if (music_ == music) {
            music_ = null;
        }
    }

    /** The session has a music track to mix into. */
    synchronized boolean hasMusic() {
        return music_ != null;
    }

    /** A voice sound starts in the mix, in its own format. */
    void voiceStarted(String name, int rate, int channels, long now) {
        final MusicTrack music;
        synchronized (this) {
            Source source = find(name);
            if (source == null || source.rate != rate || source.channels != channels) {
                if (source != null) {
                    sources_.remove(source);
                }
                source = new Source(name, Math.max(1, rate), Math.max(1, channels));
                sources_.add(source);
            }
            source.active = true;
            lastVoiceAt_ = now;
            music = music_;
        }
        // Outside the lock: the music's codec takes its own locks.
        if (music != null) {
            music.keepOpenForVoice();
        }
    }

    /** The phone stopped the voice: what is waiting still goes out. */
    synchronized void voiceStopped(String name, long now) {
        final Source source = find(name);
        if (source != null) {
            source.active = false;
        }
        lastVoiceAt_ = now;
    }

    synchronized void write(String name, byte[] pcm, long now) {
        final Source source = find(name);
        if (source != null) {
            source.append(pcm, pcm.length);
            lastVoiceAt_ = now;
        }
    }

    /** The end of the session: the voice's leftovers go. */
    synchronized void forget(String name) {
        final Source source = find(name);
        if (source != null) {
            sources_.remove(source);
        }
    }

    /** A voice is on, still waiting to go out, or ended less than RELEASE_MS ago: the music's track stays open. */
    synchronized boolean active(long now) {
        for (Source source : sources_) {
            if (source.active || source.frames > 1) {
                return true;
            }
        }
        return now - lastVoiceAt_ < RELEASE_MS;
    }

    /** Something of the voice can go out now. */
    synchronized boolean ready() {
        for (Source source : sources_) {
            if (source.flowing ? source.frames > 1 : source.canStart()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Mixes into {@code out} (16-bit little-endian, outRate, outChannels):
     * what is there times musicGain, plus the voice. True when out changed.
     */
    synchronized boolean mixInto(byte[] out, int length, int outRate, int outChannels, float musicGain) {
        if (outRate <= 0 || outChannels <= 0) {
            return false;
        }
        final int frames = length / (2 * outChannels);
        boolean changed = false;
        final int gain = Math.max(0, Math.min(Q15_ONE, Math.round(musicGain * Q15_ONE)));
        if (gain != Q15_ONE) {
            scale(out, frames * outChannels * 2, gain);
            changed = true;
        }
        for (Source source : sources_) {
            if (!source.flowing) {
                if (!source.canStart()) {
                    continue;
                }
                source.flowing = true;
                source.pos = 0;
            }
            final int step = (int) (((long) source.rate << 16) / outRate);
            int frame = 0;
            for (; frame < frames; frame++) {
                final int i = source.pos >>> 16;
                if (i + 1 >= source.frames) {
                    break; // waits for the phone's next packet
                }
                // Q15 fraction: (b - a) * fraction stays inside an int.
                final int fraction = (source.pos & 0xFFFF) >>> 1;
                for (int c = 0; c < outChannels; c++) {
                    final int sc = c < source.channels ? c : source.channels - 1;
                    final int a = source.sample(i, sc);
                    final int b = source.sample(i + 1, sc);
                    final int voice = a + (((b - a) * fraction) >> 15);
                    final int index = (frame * outChannels + c) << 1;
                    int sum = ((out[index] & 0xff) | (out[index + 1] << 8)) + voice;
                    if (sum > Short.MAX_VALUE) {
                        sum = Short.MAX_VALUE;
                    } else if (sum < Short.MIN_VALUE) {
                        sum = Short.MIN_VALUE;
                    }
                    out[index] = (byte) sum;
                    out[index + 1] = (byte) (sum >> 8);
                }
                source.pos += step;
            }
            if (frame > 0) {
                changed = true;
            }
            final int consumed = source.pos >>> 16;
            source.drop(consumed);
            source.pos -= consumed << 16;
            if (frame < frames && !source.active && source.frames <= 1) {
                // The sound has gone out to its last frame.
                source.frames = 0;
                source.flowing = false;
                source.pos = 0;
            }
        }
        return changed;
    }

    private static void scale(byte[] pcm, int length, int gainQ15) {
        for (int i = 0; i + 1 < length; i += 2) {
            final int sample = ((pcm[i] & 0xff) | (pcm[i + 1] << 8)) * gainQ15 >> 15;
            pcm[i] = (byte) sample;
            pcm[i + 1] = (byte) (sample >> 8);
        }
    }

    private Source find(String name) {
        for (Source source : sources_) {
            if (source.name.equals(name)) {
                return source;
            }
        }
        return null;
    }
}
