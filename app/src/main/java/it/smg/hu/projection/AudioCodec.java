package it.smg.hu.projection;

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

import it.smg.libs.common.Log;

public class AudioCodec implements IAudioCodec, Runnable {
    private static final String TAG = "AudioCodec";

    /** Packets kept before the oldest goes, unless the output asks for more. */
    static final int DEFAULT_QUEUE = 32;
    /** While holding, silence is topped up in pieces of this length... */
    private static final int SILENCE_PIECE_MS = 20;
    /** ...whenever less than this is left to play, so a new sound waits little behind it. */
    private static final int SILENCE_AHEAD_MS = 60;

    private final String name_;
    private final int streamType_;
    private final int sampleRate_;
    private final int channelConfig_;
    private final int sampleSize_;
    protected AtomicBoolean running_;

    private final BlockingQueue<byte[]> queue_;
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
    /** Silence before a freshly opened track's first sound, and how long to keep it open after the phone stops (VoiceHold). */
    private volatile int leadInMs_;
    private volatile int holdMs_;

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
                return AudioFormat.CHANNEL_OUT_7POINT1_SURROUND;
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
    public void padding(int leadInMs, int holdMs) {
        leadInMs_ = Math.max(0, leadInMs);
        holdMs_ = Math.max(0, holdMs);
        AudioStats.onPadding(name_, leadInMs_, holdMs_);
    }

    @Override
    public void write(ByteBuffer buffer, long timestamp) {
        if (Log.isVerbose()) Log.v(TAG, "buffer size: " + buffer.limit());
        ByteBuffer source = buffer.slice();
        final int size = source.remaining();
        if (size <= 0) {
            return;
        }
        final byte[] data = new byte[size];
        source.get(data);

        final boolean dropped = !queue_.offer(data);
        if (dropped) {
            queue_.poll();
            queue_.offer(data);
        }
        AudioStats.onPacket(name_, data, dropped);
    }

    @Override
    public synchronized void start() {
        if (Log.isInfo()) Log.i(TAG, "Start");

        Thread codecThread = null;
        boolean resumed = false;
        synchronized (state_) {
            if (holding_ && running_.get() && codecThread_ != null) {
                // Started again while the track is still open on silence:
                // carry on with it, no new track and no lead-in.
                hold_.resume();
                holding_ = false;
                resumed = true;
            } else if (running_.get()) {
                return;
            } else {
                running_.set(true);
                hold_.cancel();
                holding_ = false;
                codecThread = new Thread(this);
                codecThread.setName(name_);
                // Published before start() so the new thread's own identity check passes.
                codecThread_ = codecThread;
            }
        }
        AudioStats.onStart(name_);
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

        queue_.clear();
        if (Log.isDebug()) Log.d(TAG, "queue empty");
    }

    @Override
    public void delete() {
    }

    /** True when the hold is over and this thread, still the owner, is to close the track. */
    private boolean holdOver(Thread self) {
        synchronized (state_) {
            if (codecThread_ == self && holding_ && hold_.expired(SystemClock.uptimeMillis())) {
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
        AudioTrack audioTrack;
        try {
            int bufferSize = AudioTrack.getMinBufferSize(sampleRate_, channels2num(channelConfig_), sampleSizeFromInt(sampleSize_));
            if (bufferSize <= 0) {
                Log.e(TAG, "Invalid AudioTrack buffer size " + bufferSize);
                AudioStats.onTrackFailed(name_, "buffer " + bufferSize);
                if (codecThread_ == self) {
                    running_.set(false);
                }
                return;
            }
            if (Log.isInfo()) Log.i(TAG, "Buffer size " + bufferSize + "*3");
            audioTrack = new AudioTrack(streamType_, sampleRate_, channels2num(channelConfig_), sampleSizeFromInt(sampleSize_), bufferSize * 3, AudioTrack.MODE_STREAM);
            if (audioTrack.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "AudioTrack not initialized (state=" + audioTrack.getState() + ")");
                AudioStats.onTrackFailed(name_, "state " + audioTrack.getState());
                audioTrack.release();
                if (codecThread_ == self) {
                    running_.set(false);
                }
                return;
            }
        } catch (Exception e) {
            Log.e(TAG, "error in audiotrack creation", e);
            AudioStats.onTrackFailed(name_, "create " + e.getClass().getSimpleName());
            if (codecThread_ == self) {
                running_.set(false);
            }
            return;
        }

        if (Log.isInfo()) Log.i(TAG, "initialized");

        final int frameBytes = Math.max(1, channelConfig_ * Math.max(1, sampleSize_ / 8));
        final byte[] silence = new byte[VoiceHold.silenceBytes(SILENCE_PIECE_MS, sampleRate_, channelConfig_, sampleSize_)];
        final long silenceAheadFrames = (long) sampleRate_ * SILENCE_AHEAD_MS / 1000L;
        long framesWritten = 0;
        boolean holdEnded = false;
        try {
            if (Log.isInfo()) Log.i(TAG, "starting audiotrack");
            audioTrack.play();

            // A freshly opened voice channel: silence first, so the head
            // unit's fade passes on it instead of on the first words.
            final int leadInBytes = VoiceHold.silenceBytes(leadInMs_, sampleRate_, channelConfig_, sampleSize_);
            if (leadInBytes > 0) {
                final int written = audioTrack.write(new byte[leadInBytes], 0, leadInBytes);
                if (written > 0) {
                    framesWritten += written / frameBytes;
                }
            }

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
                if (data != null){
                    int written = audioTrack.write(data, 0, data.length);
                    if (written < 0) {
                        Log.e(TAG, "AudioTrack.write failed: " + written);
                        AudioStats.onWriteError(name_, written);
                        if (codecThread_ == self) {
                            running_.set(false);
                        }
                        break;
                    }
                    framesWritten += written / frameBytes;
                } else if (holding_) {
                    if (holdOver(self)) {
                        holdEnded = true;
                        break;
                    }
                    // Keep the head unit's channel open: a little silence
                    // ahead at all times, not a whole buffer of it.
                    final long played = audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                    if (silence.length > 0 && framesWritten - played < silenceAheadFrames) {
                        final int written = audioTrack.write(silence, 0, silence.length);
                        if (written > 0) {
                            framesWritten += written / frameBytes;
                        }
                    }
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
            } catch (IllegalStateException e) {
                Log.e(TAG, "error stopping audiotrack", e);
            }
            audioTrack.release();
            if (Log.isInfo()) Log.i(TAG, "audiotrack released");
        }

        if (Log.isVerbose()) Log.v(TAG + "_" + name_, "thread ended");
    }
}
