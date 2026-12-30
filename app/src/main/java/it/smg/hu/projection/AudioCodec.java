package it.smg.hu.projection;

import it.smg.hu.config.DriveTrace;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Process;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import it.smg.hu.manager.Interruptions;
import it.smg.libs.common.Log;

public class AudioCodec implements IAudioCodec, Runnable {
    private static final String TAG = "AudioCodec";
    private static final int[] TRACE_PLAY_MS = {0, 400, 1500, 3000, 6000, 10000, 15000, 20000, 25000};

    /** Packets kept before the oldest goes, unless the output asks for more. */
    static final int DEFAULT_QUEUE = 32;
    /** While holding, silence is topped up in pieces of this length... */
    private static final int SILENCE_PIECE_MS = 20;
    /** ...whenever less than this is left to play, so a new sound waits little behind it. */
    private static final int SILENCE_AHEAD_MS = 60;

    private final String name_;
    /** Chosen again at each sound for the voice channels (VoiceRoute); a track opens on it. */
    private volatile int streamType_;
    /** Where the track opens if streamType_ refuses it (VoiceRoute: the interruption); -1 for nowhere else. */
    private volatile int fallbackStreamType_ = -1;
    /** The stream of the track open now, if any. */
    private volatile int trackStreamType_;
    private final int sampleRate_;
    private final int channelConfig_;
    private final int sampleSize_;
    protected AtomicBoolean running_;

    private final BlockingQueue<byte[]> queue_;
    private final PcmPool pool_ = new PcmPool();
    /**
     * The thread that currently owns playback. Written by start()/stop() on the
     * session threads and read by the playback loop to notice it has been
     * superseded, so it is published explicitly.
     */
    private volatile Thread codecThread_;

    /**
     * running_, codecThread_ and the hold change together under this lock.
     * The playback thread takes only this one, never the codec's monitor,
     * which stop() holds while it waits for that thread.
     */
    private final Object state_ = new Object();
    private final VoiceHold hold_ = new VoiceHold();
    private volatile boolean holding_;
    private volatile boolean monitorStartup_;
    /** Silence before a freshly opened track's first sound, and how long to keep it open after the phone stops (VoiceHold). */
    private volatile int leadInMs_;
    private volatile int holdMs_;
    /** The music: lowered while a voice plays with it (VoiceDucking). */
    private volatile boolean followsDucking_;
    /** A voice playing with the music: tells VoiceDucking when it is heard. */
    private volatile boolean reportsVoice_;
    /** A voice on the driver's speaker: VoiceVolume's gain applies to it. */
    private volatile boolean appliesVoiceGain_;
    /** Its audible packets give the steering wheel's volume keys to it (VoiceVolume). */
    private volatile boolean voiceTakesKeys_;

    public AudioCodec(String name, int streamType, int sampleRate, int channelConfig, int sampleSize){
        this(name, streamType, sampleRate, channelConfig, sampleSize, DEFAULT_QUEUE);
    }

    public AudioCodec(String name, int streamType, int sampleRate, int channelConfig, int sampleSize, int queueCapacity){
        name_ = name;
        streamType_ = streamType;
        sampleRate_ = sampleRate;
        channelConfig_ = channelConfig;
        sampleSize_ = sampleSize;
        running_ = new AtomicBoolean(false);

        queue_ = new ArrayBlockingQueue<>(Math.max(DEFAULT_QUEUE, queueCapacity));
        AudioStats.configure(name, sampleRate, channelConfig, sampleSize, streamType);
    }

    private static int channels2num(int channels){
        switch (channels){
            case 1:
                return AudioFormat.CHANNEL_OUT_MONO;
            case 2:
                return AudioFormat.CHANNEL_OUT_STEREO;
            case 4:
                return AudioFormat.CHANNEL_OUT_QUAD;
            case 6:
                return AudioFormat.CHANNEL_OUT_5POINT1;
            case 8:
                return android.os.Build.VERSION.SDK_INT >= 23
                        ? AudioFormat.CHANNEL_OUT_7POINT1_SURROUND : AudioFormat.CHANNEL_OUT_7POINT1;
            default:
                return -1;
        }
    }

    public static int sampleSizeFromInt(int sampleSize){
        switch (sampleSize){
            case 16:
                return AudioFormat.ENCODING_PCM_16BIT;
            case 8:
                return AudioFormat.ENCODING_PCM_8BIT;
            default:
                return -1;
        }
    }

    @Override
    public void streamType(int streamType, int fallbackStreamType) {
        fallbackStreamType_ = fallbackStreamType;
        if (streamType_ != streamType) {
            streamType_ = streamType;
            AudioStats.onStreamType(name_, streamType);
        }
    }

    @Override
    public void followDucking(boolean follow) {
        followsDucking_ = follow;
    }

    @Override
    public void reportVoice(boolean report) {
        reportsVoice_ = report;
    }

    @Override
    public void voiceGain(boolean applies, boolean takesVolumeKeys) {
        appliesVoiceGain_ = applies;
        voiceTakesKeys_ = applies && takesVolumeKeys;
    }

    @Override
    public void padding(int leadInMs, int holdMs) {
        leadInMs_ = Math.max(0, leadInMs);
        holdMs_ = Math.max(0, holdMs);
        AudioStats.onPadding(name_, leadInMs_, holdMs_);
    }

    @Override
    public void write(ByteBuffer buffer, long timestamp) {
        if (Log.isVerbose()) Log.v(TAG, "buffer size: " + buffer.limit());
        if (!buffer.hasRemaining()) return;
        final byte[] data = pool_.copy(buffer);

        // Read voice samples before handing them to the player, which can
        // change their gain in place. Release only checks the initial silence.
        final boolean duck = reportsVoice_;
        final boolean keys = voiceTakesKeys_;
        final boolean audible = (duck || keys) && VoiceDucking.audible(data);
        if (it.smg.hu.BuildConfig.DEBUG || DriveTrace.enabled()) {
            AudioStats.onPacket(name_, data, false);
        } else if (monitorStartup_) {
            monitorStartup_ = AudioStats.observeStartup(name_, data);
        }
        if (!queue_.offer(data)) {
            final byte[] old = queue_.poll();
            pool_.release(old);
            if (old != null && (it.smg.hu.BuildConfig.DEBUG || DriveTrace.enabled())) AudioStats.onDrop(name_);
            if (!queue_.offer(data)) {
                pool_.release(data);
                if (it.smg.hu.BuildConfig.DEBUG || DriveTrace.enabled()) AudioStats.onDrop(name_);
                return;
            }
        }
        if (audible) {
            final long now = SystemClock.uptimeMillis();
            if (duck) VoiceDucking.app().voiceHeard(now);
            if (keys) VoiceVolume.app().voiceHeard(now);
        }
    }

    @Override
    public synchronized void prepareVoice(boolean active, int streamType, boolean guidance) {
        synchronized (state_) {
            if (!active) {
                if (guidance) hold_.endGuidance(SystemClock.uptimeMillis());
                else hold_.endPreparation(SystemClock.uptimeMillis());
                return;
            }
            // Never interrupt a sound in progress, or prepare twice.
            if (running_.get()) {
                if (!guidance) hold_.promoteToVoice(SystemClock.uptimeMillis());
                return;
            }
        }
        streamType(streamType, -1);
        begin(true, guidance);
    }

    @Override
    public synchronized void start() {
        begin(false, false);
    }

    private void begin(boolean prepare, boolean guidance) {
        if (Log.isInfo()) Log.i(TAG, prepare ? "Preparing speech on silence" : "Start");

        Thread codecThread = null;
        boolean resumed = false;
        boolean otherStream = false;
        boolean refused = false;
        synchronized (state_) {
            if (holding_ && running_.get() && codecThread_ != null) {
                if (trackStreamType_ == streamType_) {
                    // Started again while the track is still open on silence:
                    // carry on with it, no new track and no lead-in.
                    hold_.resume();
                    holding_ = false;
                    resumed = true;
                } else {
                    otherStream = true;
                }
            } else if (running_.get()) {
                return;
            } else if (AudioGate.app().stuck()) {
                // The sound server has stopped answering (AudioGate): a new
                // track would only be one more call waiting in it.
                refused = true;
            } else {
                running_.set(true);
                if (prepare) hold_.prepare(SystemClock.uptimeMillis(), guidance);
                else hold_.cancel();
                holding_ = prepare;
                final int streamType = streamType_;
                final int fallback = fallbackStreamType_;
                trackStreamType_ = streamType;
                codecThread = new Thread(() -> play(streamType, fallback, prepare));
                codecThread.setName(name_);
                // Published before start() so the new thread's own identity check passes.
                codecThread_ = codecThread;
            }
        }
        if (refused) {
            Log.e(TAG, "the sound server does not answer (" + AudioGate.app().describe() + "): " + name_ + " not started");
            AudioStats.onTrackFailed(name_, "server stuck");
            StuckReport.tell();
            return;
        }
        if (otherStream) {
            // The track held open is on the other channel (VoiceRoute): close
            // it and open one where this sound goes. Nothing of the new sound
            // is queued yet, the phone sends it after the start.
            if (Log.isInfo()) Log.i(TAG, "Start: the held track is on stream " + trackStreamType_ + ", this sound on " + streamType_);
            stop();
            start();
            return;
        }
        if (!prepare) {
            AudioStats.onStart(name_);
            monitorStartup_ = it.smg.hu.manager.HondaPlatform.isAvailable();
        }
        if (resumed) {
            AudioStats.onResumed(name_);
            if (Log.isInfo()) Log.i(TAG, "Start: the held track carries on");
            return;
        }
        codecThread.start();
    }

    @Override
    public void finish() {
        synchronized (this) {
            synchronized (state_) {
                if (holdMs_ > 0 && running_.get() && codecThread_ != null) {
                    // What is queued still plays, then silence until the hold ends.
                    hold_.hold(SystemClock.uptimeMillis(), holdMs_);
                    holding_ = true;
                    AudioStats.onStop(name_);
                    if (Log.isInfo()) Log.i(TAG, "Finish: holding the track " + holdMs_ + " ms");
                    return;
                }
            }
        }
        stop();
    }

    @Override
    public synchronized void stop() {
        if (Log.isInfo()) Log.i(TAG, "Stop");
        Thread codecThread;
        synchronized (state_) {
            running_.set(false);
            hold_.cancel();
            holding_ = false;
            codecThread = codecThread_;
            // Cleared before joining, so a thread still blocked inside
            // AudioTrack.write() sees it has been superseded and bails out on its
            // own once the write returns, even if the join below times out.
            codecThread_ = null;
        }
        AudioStats.onStop(name_);

        if (codecThread != null){
            codecThread.interrupt();
            try {
                codecThread.join(1000);
                if (Log.isDebug()) Log.d(TAG + "_" + name_, "thread joined");
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }

        // Discard pending PCM atomically. The small pool only retains free packets.
        queue_.clear();
        if (Log.isDebug()) Log.d(TAG, "queue empty");
    }

    @Override
    public void delete() {
    }

    /** True when the hold is over and this thread, still the owner, is to close the track. */
    private boolean holdOver(Thread self) {
        synchronized (state_) {
            final long now = SystemClock.uptimeMillis();
            if (codecThread_ == self && holding_ && VoiceHold.microphoneOpen()) {
                // Siri is listening: its answer should find the channel open.
                hold_.keepWhileListening(now, holdMs_);
            }
            if (codecThread_ == self && holding_ && hold_.expired(now)) {
                holding_ = false;
                running_.set(false);
                codecThread_ = null;
                return true;
            }
            return false;
        }
    }

    @Override
    public void run() {
        play(streamType_, fallbackStreamType_, false);
    }

    /** A track on streamType, or null with the reason in why[0]. */
    private AudioTrack openTrack(int streamType, int bufferSize, String[] why) {
        try {
            final AudioTrack track = new AudioTrack(streamType, sampleRate_, channels2num(channelConfig_),
                    sampleSizeFromInt(sampleSize_), bufferSize * 3, AudioTrack.MODE_STREAM);
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "AudioTrack not initialized (state=" + track.getState() + ", stream " + streamType + ")");
                why[0] = "state " + track.getState();
                track.release();
                return null;
            }
            return track;
        } catch (Exception e) {
            Log.e(TAG, "error in audiotrack creation on stream " + streamType, e);
            why[0] = "create " + e.getClass().getSimpleName();
            return null;
        }
    }

    /**
     * True when the track has played all that was written to it: what comes
     * next starts as soon as it is written, not after the sound before it.
     */
    private static boolean trackEmpty(AudioTrack track, long framesWritten) {
        if (framesWritten <= 0) {
            return true;
        }
        try {
            return (track.getPlaybackHeadPosition() & 0xFFFFFFFFL) >= framesWritten;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private final class Playback extends PcmWriter {
        private final AudioTrack track;
        private final Thread owner = Thread.currentThread();
        private final EchoCanceller.Tap echo;
        private final int frameBytes;
        private long frames;

        Playback(AudioTrack track) {
            this.track = track;
            echo = EchoCanceller.app().tap(sampleRate_, channelConfig_, sampleSize_);
            frameBytes = Math.max(1, channelConfig_ * Math.max(1, sampleSize_ / 8));
        }

        @Override boolean active() {
            return running_.get() && codecThread_ == owner && !owner.isInterrupted();
        }

        @Override int write(byte[] data, int offset, int length) {
            return track.write(data, offset, length);
        }

        boolean send(byte[] data, float gain, boolean silence) {
            final boolean listening = echo != null && echo.listening();
            final boolean empty = listening && trackEmpty(track, frames);
            final long start = listening ? echo.writeStart() : 0;
            final int result = writeFully(data);
            final int complete = accepted - accepted % frameBytes;
            frames += complete / frameBytes;
            if (!active()) return false;
            if (listening && complete > 0) {
                echo.accepted(silence ? null : data, complete, gain, empty, start);
            }
            if (result > 0) return true;
            AudioStats.onWriteError(name_, result);
            // Bound a stall to this packet. A negative driver error ends the track.
            if (result == 0) return true;
            Log.e(TAG, "AudioTrack.write failed: " + result);
            synchronized (state_) {
                if (codecThread_ == owner) running_.set(false);
            }
            return false;
        }
    }

    private void play(int streamType, int fallback, boolean prepared) {
        // The AudioTrack is owned by this thread alone. It used to be a field, so
        // a playback thread that outlived its stop() (the join below is bounded)
        // could release the track a freshly started thread was already writing to.
        final Thread self = Thread.currentThread();
        // Feeding the AudioTrack late is an audible gap; run like the
        // framework's own audio threads (from josepabulo/OpenDroidAuto).
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        } catch (RuntimeException e) {
            if (Log.isWarn()) Log.w(TAG, "audio thread priority not changed", e);
        }
        // Asking for the buffer's size and opening the track go to the sound
        // server and wait for it: counted, so that if it never answers no
        // more calls are sent after this one (AudioGate).
        final AudioGate gate = AudioGate.app();
        final String[] why = new String[1];
        AudioTrack audioTrack = null;
        final Object opening = gate.enter(name_ + " open");
        try {
            final int bufferSize;
            try {
                bufferSize = AudioTrack.getMinBufferSize(sampleRate_, channels2num(channelConfig_), sampleSizeFromInt(sampleSize_));
            } catch (RuntimeException e) {
                Log.e(TAG, "error in audiotrack creation", e);
                AudioStats.onTrackFailed(name_, "create " + e.getClass().getSimpleName());
                if (codecThread_ == self) {
                    running_.set(false);
                }
                return;
            }
            if (bufferSize <= 0) {
                Log.e(TAG, "Invalid AudioTrack buffer size " + bufferSize);
                AudioStats.onTrackFailed(name_, "buffer " + bufferSize);
                if (codecThread_ == self) {
                    running_.set(false);
                }
                return;
            }
            if (codecThread_ != self) {
                // Stopped while the sound server kept this waiting: there is
                // nothing left to play, so no track is opened for it.
                if (Log.isInfo()) Log.i(TAG, "stopped before the track opened");
                return;
            }
            if (Log.isInfo()) Log.i(TAG, "Buffer size " + bufferSize + "*3");
            audioTrack = openTrack(streamType, bufferSize, why);
            if (audioTrack == null && fallback >= 0 && fallback != streamType) {
                // The voice on the music's channel refused: this sound goes on
                // the interruption, as before, rather than being lost.
                AudioStats.onFallback(name_, "s" + streamType + " " + why[0]);
                if (Log.isWarn()) Log.w(TAG, "stream " + streamType + " refused the track (" + why[0] + "): stream " + fallback);
                audioTrack = openTrack(fallback, bufferSize, why);
                if (audioTrack != null) {
                    synchronized (state_) {
                        if (codecThread_ == self) {
                            trackStreamType_ = fallback;
                        }
                    }
                }
            }
        } finally {
            gate.leave(opening);
        }
        if (audioTrack == null) {
            AudioStats.onTrackFailed(name_, why[0]);
            if (codecThread_ == self) {
                running_.set(false);
            }
            return;
        }

        if (Log.isInfo()) Log.i(TAG, "initialized");
        // Known to the ways out of the application that do not wait for this
        // thread (LiveTracks), and, on the Honda's interruption streams,
        // marked open until it is closed (InterruptionMark).
        LiveTracks.add(audioTrack);
        final int openStream = audioTrack.getStreamType();
        boolean marked = false;

        final Playback output = new Playback(audioTrack);
        final byte[] silence = new byte[VoiceHold.silenceBytes(SILENCE_PIECE_MS, sampleRate_, channelConfig_, sampleSize_)];
        final long silenceAheadFrames = (long) sampleRate_ * SILENCE_AHEAD_MS / 1000L;
        boolean holdEnded = false;
        float gain = 1f;
        long gainAt = SystemClock.uptimeMillis();
        try {
            if (Log.isInfo()) Log.i(TAG, "starting audiotrack");
            if (followsDucking_) {
                // A voice already speaking: start low, not with a jump.
                gain = VoiceDucking.app().gain(gainAt);
                if (gain != 1f) {
                    audioTrack.setStereoVolume(gain, gain);
                }
            }
            Interruptions.onPlay(openStream);
            marked = true;
            // On the Honda's interruption streams this also tells the head
            // unit that a voice begins, and waits for its answer.
            if (DriveTrace.enabled()) DriveTrace.event(name_ + " calling play stream=" + openStream);
            final Object starting = gate.enter(name_ + " play");
            try {
                audioTrack.play();
            } finally {
                gate.leave(starting);
            }

            // A freshly opened voice channel: silence first, so the head
            // unit's fade passes on it instead of on the first words.
            final long playAt = SystemClock.uptimeMillis();
            boolean firstPacket = prepared;
            int traceIndex = DriveTrace.enabled() ? 0 : TRACE_PLAY_MS.length;
            if (traceIndex == 0) DriveTrace.event(name_ + " play stream=" + openStream + " prepared=" + prepared);
            final int leadInBytes = VoiceHold.silenceBytes(prepared ? 0 : leadInMs_, sampleRate_, channelConfig_, sampleSize_);
            if (leadInBytes > 0 && !output.send(new byte[leadInBytes], 1f, true)) return;

            if (Log.isVerbose()) Log.v(TAG + "_" + name_, "running thread");
            // codecThread_ != self means stop() (or a restart) has moved on
            // without us: give up playback instead of fighting the new thread.
            while (running_.get() && codecThread_ == self) {
                byte[] data = null;
                try {
                    data = queue_.poll(holding_ ? 10 : 50, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
                try {
                    if (followsDucking_) {
                        final long now = SystemClock.uptimeMillis();
                        final float next = VoiceDucking.ramp(gain, VoiceDucking.app().gain(now), now - gainAt);
                        gainAt = now;
                        if (next != gain) {
                            gain = next;
                            audioTrack.setStereoVolume(gain, gain);
                        }
                    }
                    if (data != null && appliesVoiceGain_) {
                        // The head unit's volume does not reach this channel: its own gain.
                        VoiceVolume.apply(data, data.length, VoiceVolume.app().gain());
                    }
                    if (data != null) {
                        if (firstPacket) {
                            firstPacket = false;
                            if (Log.isInfo()) {
                                final long played = audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                                Log.i(TAG, "speech first packet after " + (SystemClock.uptimeMillis() - playAt)
                                        + " ms, played " + played * 1000 / sampleRate_
                                        + " ms, queued " + Math.max(0L, output.frames - played) * 1000 / sampleRate_ + " ms");
                            }
                        }
                        boolean tracing = traceIndex < TRACE_PLAY_MS.length && DriveTrace.enabled();
                        long before = tracing ? SystemClock.uptimeMillis() : 0;
                        if (!output.send(data, gain, false)) break;
                        if (tracing) {
                            long now = SystemClock.uptimeMillis();
                            long age = now - playAt;
                            if (age >= TRACE_PLAY_MS[traceIndex] || now - before >= 500) {
                                try {
                                    long played = audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                                    DriveTrace.event(name_ + (traceIndex == 0 ? " first" : " progress")
                                            + " write=" + output.accepted + "/" + data.length
                                            + " writeMs=" + (now - before) + " sincePlayMs=" + age
                                            + " renderedMs=" + played * 1000 / sampleRate_);
                                } catch (RuntimeException unavailable) {
                                    DriveTrace.event(name_ + " position unavailable");
                                }
                                while (traceIndex < TRACE_PLAY_MS.length && age >= TRACE_PLAY_MS[traceIndex]) {
                                    traceIndex++;
                                }
                            }
                        }
                    } else if (holding_) {
                        if (holdOver(self)) {
                            holdEnded = true;
                            break;
                        }
                        // Keep the head unit's channel open: a little silence
                        // ahead at all times, not a whole buffer of it.
                        final long played = audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                        // ICS can require a full track buffer to get the head
                        // moving. Prime in small pieces, then keep just a short
                        // reserve. Never enqueue a whole second ahead of speech.
                        if (silence.length > 0 && ((prepared && played == 0)
                                || output.frames - played < silenceAheadFrames)) {
                            if (!output.send(silence, 1f, true)) break;
                        }
                    }
                } finally {
                    if (data != null) pool_.release(data);
                }
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "error in audiotrack playback", e);
            AudioStats.onTrackFailed(name_, "play " + e.getClass().getSimpleName());
            if (codecThread_ == self) {
                running_.set(false);
            }
        } finally {
            if (Log.isInfo()) Log.i(TAG, holdEnded ? "hold over: stop audiotrack" : "stop audiotrack");
            // Stopping and releasing go to the sound server too. Whatever
            // happens in there, the count is given back: a call left counted
            // by mistake would keep every sound out for good.
            final Object closing = gate.enter(name_ + " close");
            try {
                try {
                    if (audioTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                        if (!holdEnded) {
                            // flush() is a no-op while playing; pause before flushing pending PCM frames.
                            audioTrack.pause();
                            audioTrack.flush();
                        }
                        // After a hold only silence is left: let it end on its own.
                        audioTrack.stop();
                    }
                } catch (RuntimeException e) {
                    Log.e(TAG, "error stopping audiotrack", e);
                }
                audioTrack.release();
            } finally {
                gate.leave(closing);
                LiveTracks.remove(audioTrack);
                if (marked) {
                    Interruptions.onClosed(openStream);
                }
            }
            if (Log.isInfo()) Log.i(TAG, "audiotrack released");
        }

        if (Log.isVerbose()) Log.v(TAG + "_" + name_, "thread ended");
    }
}
