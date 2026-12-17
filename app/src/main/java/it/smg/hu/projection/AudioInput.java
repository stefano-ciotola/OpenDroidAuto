package it.smg.hu.projection;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.Keep;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.libs.common.Log;

public class AudioInput extends it.smg.libs.aasdk.projection.AudioInput {

    private static final String TAG = "AudioInput";
    /** How long the microphone's opening waits for the Honda's voice mode. */
    private static final long VOICE_MODE_WAIT_MS = 600;
    /**
     * The voice leaves in pieces this long: recorded by a thread of their own
     * and handed over as soon as the session asks (MicQueue). It used to leave
     * in pieces of one AudioRecord minimum buffer, read only after the
     * previous one had gone out over USB.
     */
    static final int PIECE_MS = 20;
    /** The most a piece waits for the sending; older ones go (MicQueue). */
    static final int MAX_WAIT_MS = 240;
    /** How long a wait on the queue lasts before checking the microphone is still open. */
    private static final long TAKE_WAIT_MS = 100;
    /** A read of the recorder that waited this long waited for a new block from the Honda. */
    private static final long BLOCK_WAIT_MS = 5;
    /** The rate the microphone is recorded at when "48 kHz" is on (Avanzate > Honda). */
    static final int FAST_CAPTURE_RATE = 48000;

    private final Settings settings_;
    private final ReentrantReadWriteLock recordLock_ = new ReentrantReadWriteLock();

    private volatile AudioRecord audioRecord_;
    private volatile boolean isActive_;
    private volatile MicQueue queue_;
    /** AudioRecord's minimum buffer, for its own buffer. */
    private int minBuffer_;
    private int pieceBytes_;

    public AudioInput(){
        settings_ = Settings.instance();

        sampleSize_ = settings_.audio.micSampleSize();
        sourceType_ = settings_.audio.micSource();
        sampleRate_ = settings_.audio.micSampleRate();
        channelConfig_ = settings_.audio.micChannelCount();
        MicStats.configure(sourceType_, sampleRate_, channelConfig_, sampleSize_);
    }

    private HondaConnectManager hondaManager() {
        return settings_.advanced.hondaIntegrationEnabled() ? HondaConnectManager.instance() : null;
    }

    @Keep
    @Override
    public boolean open() {
        minBuffer_ = AudioRecord.getMinBufferSize(sampleRate_, channels2num(channelConfig_), sampleSizeFromInt(sampleSize_));

        if (minBuffer_ <= 0) {
            Log.e(TAG, "Invalid AudioRecord min buffer size " + minBuffer_ + " sampleRate=" + sampleRate_ + " channelMask=" + channelConfig_ + " sampleSize=" + sampleSize_);
            return false;
        }

        final int frameBytes = Math.max(1, channelConfig_) * Math.max(1, sampleSize_ / 8);
        pieceBytes_ = Math.max(frameBytes, sampleRate_ * PIECE_MS / 1000 * frameBytes);
        // What the session reads at once (its buffer): all that may wait in
        // the queue, so one message catches up after a slow send.
        bufferSize_ = Math.max(pieceBytes_, sampleRate_ * MAX_WAIT_MS / 1000 * frameBytes);
        if (Log.isInfo()) Log.i(TAG, "open: min buffer " + minBuffer_ + " B, pieces " + pieceBytes_ + " B, reads up to " + bufferSize_ + " B");
        return true;
    }

    public static int sampleSizeFromInt(int sampleSize){
        switch (sampleSize){
            case 16:
                return AudioFormat.ENCODING_PCM_16BIT;
            case 8:
                return AudioFormat.ENCODING_PCM_8BIT;
            default:
                return AudioFormat.ENCODING_INVALID;
        }
    }

    public static int channels2num(int channelCount) {
        switch (channelCount) {
            case 2:
                return AudioFormat.CHANNEL_IN_STEREO;
            case 1:
            default:
                return AudioFormat.CHANNEL_IN_MONO;
        }
    }

    @Keep
    @Override
    public boolean isActive() {
        return isActive_;
    }

    @Keep
    @Override
    public int read(ByteBuffer buffer) {
        // Called by the session (native) for the next message: whatever the
        // recording thread gathered since the last one, at least one piece.
        if (buffer.remaining() <= 0) {
            return -1;
        }
        final MicQueue queue = queue_;
        if (queue == null || !isActive_) {
            return -1;
        }
        buffer.order(ByteOrder.nativeOrder());
        final ByteBuffer out = buffer.duplicate();
        int taken;
        try {
            do {
                taken = queue.take(out, TAKE_WAIT_MS);
            } while (taken == 0 && isActive_);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
        if (taken <= 0) {
            return -1;
        }
        MicStats.onRead(buffer, taken, sampleSize_ == 16);
        MicStats.onTaken(SystemClock.uptimeMillis() - queue.lastTakenAt(), queue.dropped());
        return taken;
    }

    /**
     * The recording thread: reads the microphone in pieces of PIECE_MS and
     * queues them, never waiting for the sending.
     */
    private void recordLoop(AudioRecord record, MicQueue queue, int factor) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        final byte[] piece = new byte[pieceBytes_];
        // Recorded faster than it is sent: read factor times as much, then bring it down.
        final byte[] captured = factor > 1 ? new byte[pieceBytes_ * factor] : piece;
        final Decimator decimator = factor > 1 ? new Decimator(factor, Math.max(1, channelConfig_)) : null;
        // The Honda's driver hands the microphone over in blocks (4096 bytes:
        // 128 ms at 16 kHz mono): a read that had to wait marks one arriving.
        long lastBlockAt = 0;
        try {
            while (true) {
                final int read;
                final long readAt = SystemClock.uptimeMillis();
                recordLock_.readLock().lock();
                try {
                    if (!isActive_ || audioRecord_ != record) {
                        return;
                    }
                    read = record.read(captured, 0, captured.length);
                } catch (IllegalStateException e) {
                    if (isActive_) {
                        Log.e(TAG, "AudioRecord read failed", e);
                        MicStats.onReadError();
                    }
                    return;
                } finally {
                    recordLock_.readLock().unlock();
                }
                if (read < 0) {
                    if (isActive_) {
                        MicStats.onReadError();
                    }
                    return;
                }
                if (read == 0) {
                    // Nothing and no error: do not spin on it.
                    SystemClock.sleep(5);
                    continue;
                }
                final long now = SystemClock.uptimeMillis();
                if (now - readAt >= BLOCK_WAIT_MS) {
                    if (lastBlockAt > 0) {
                        MicStats.onBlock(now - lastBlockAt);
                    }
                    lastBlockAt = now;
                }
                if (decimator != null) {
                    final int length = decimator.process(captured, read, piece);
                    if (length > 0) {
                        queue.put(piece, length, now);
                    }
                } else {
                    queue.put(piece, read, now);
                }
            }
        } finally {
            queue.close();
        }
    }

    /** 3 to record 16 kHz at 48 kHz when asked for; 1 when not, or when it cannot apply. */
    private int fastCaptureFactor() {
        if (!settings_.audio.micFastCapture() || sampleSize_ != 16 || sampleRate_ <= 0
                || FAST_CAPTURE_RATE % sampleRate_ != 0) {
            return 1;
        }
        return Math.max(1, FAST_CAPTURE_RATE / sampleRate_);
    }

    /** Why the last openRecord failed ("config", "init", "start", "state 1"...). */
    private String openFailure_ = "";

    /**
     * An AudioRecord at this rate, recording; null if the Honda refuses it
     * (openFailure_ says how), with nothing left open.
     */
    private AudioRecord openRecord(int rate) {
        final int minBuffer = AudioRecord.getMinBufferSize(rate, channels2num(channelConfig_), sampleSizeFromInt(sampleSize_));
        if (minBuffer <= 0) {
            openFailure_ = "min buffer " + minBuffer + " at " + rate;
            return null;
        }
        final AudioRecord record;
        try {
            // Its own buffer is only a margin now: the recording thread empties it as it fills.
            record = new AudioRecord(sourceType_, rate, channels2num(channelConfig_), sampleSizeFromInt(sampleSize_), minBuffer * 4);
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid AudioRecord configuration at " + rate + " Hz", e);
            openFailure_ = "config";
            return null;
        }
        if (Log.isDebug()) Log.d(TAG, "State: " + record.getState() + ", recording state: " + record.getRecordingState());
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            openFailure_ = "init";
            release(record);
            return null;
        }
        try {
            record.startRecording();
        } catch (IllegalStateException e) {
            Log.e(TAG, "Unable to start microphone recording at " + rate + " Hz", e);
            openFailure_ = "start";
            release(record);
            return null;
        }
        if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            Log.e(TAG, "wrong recording state " + record.getRecordingState() + " at " + rate + " Hz");
            openFailure_ = "state " + record.getRecordingState();
            try {
                record.stop();
            } catch (IllegalStateException ignored) {
            }
            release(record);
            return null;
        }
        if (Log.isInfo()) Log.i(TAG, "recording at " + rate + " Hz, buffer " + (minBuffer * 4) + " B");
        return record;
    }

    private static void release(AudioRecord record) {
        try {
            record.release();
        } catch (Throwable ignored) {
        }
    }

    @Keep
    @Override
    public boolean start() {
        if (audioRecord_ != null) {
            stop();
        }

        // The source is read at each opening (Avanzate > Honda), so a change is
        // tried at the next Siri or call without reconnecting.
        sourceType_ = settings_.audio.micSource();
        MicStats.configure(sourceType_, sampleRate_, channelConfig_, sampleSize_);
        if (pieceBytes_ <= 0 && !open()) {
            // The session always opens before it starts; without the sizes there is nothing to record into.
            MicStats.onOpenFailed("sizes");
            return false;
        }

        // The Honda's voice mode (Avanzate > Honda, off by default) before the
        // recording, waited for: its echo canceller has to be on first.
        HondaConnectManager hondaManager = hondaManager();
        if (hondaManager != null) {
            MicStats.onVoiceMode(hondaManager.startMicSessionAndWait(VOICE_MODE_WAIT_MS));
        }

        // At 48 kHz when asked (Avanzate > Honda) and Android Auto's rate divides
        // it: the Honda's blocks are a fixed 4096 bytes, so they come three
        // times as often; the recording thread brings it back down (Decimator).
        // Refused, it records at Android Auto's own rate, as before.
        final int fastFactor = fastCaptureFactor();
        AudioRecord record = null;
        int factor = 1;
        if (fastFactor > 1) {
            record = openRecord(sampleRate_ * fastFactor);
            if (record != null) {
                factor = fastFactor;
            } else {
                MicStats.onFastCaptureRefused(openFailure_);
            }
        }
        if (record == null) {
            record = openRecord(sampleRate_);
        }
        if (record == null) {
            MicStats.onOpenFailed(openFailure_);
            if (hondaManager != null) {
                hondaManager.stopMicSession();
            }
            stop();
            return false;
        }
        MicStats.onCaptureRate(sampleRate_ * factor);

        final MicQueue queue = new MicQueue(pieceBytes_, Math.max(1, MAX_WAIT_MS / PIECE_MS));
        recordLock_.writeLock().lock();
        try {
            audioRecord_ = record;
            queue_ = queue;
            isActive_ = true;
        } finally {
            recordLock_.writeLock().unlock();
        }
        MicStats.onOpened();
        MicStats.onPieces(PIECE_MS);
        final AudioRecord started = record;
        final int captureFactor = factor;
        final Thread recorder = new Thread(() -> recordLoop(started, queue, captureFactor), "ODA-Mic");
        recorder.start();
        return true;
    }

    @Keep
    @Override
    public void stop() {
        if (Log.isInfo()) Log.i(TAG, "stop -> isActive= " + isActive_);

        boolean wasActive = isActive_;
        isActive_ = false;
        final MicQueue queue = queue_;
        if (queue != null) {
            queue.close(); // a session read waiting on it returns
        }
        AudioRecord record = audioRecord_;

        if (record != null) {
            if (Log.isDebug()) Log.d(TAG, "stop audioRecord");
            try {
                record.stop();
            } catch (IllegalStateException e) {
                Log.e(TAG, "stop audioRecord error", e);
            }
        }

        // Release only after any in-flight read() exits so API 15 libmedia never frees native buffers mid-read.
        recordLock_.writeLock().lock();
        try {
            record = audioRecord_;
            audioRecord_ = null;
            queue_ = null;
            if (record != null) {
                if (Log.isDebug()) Log.d(TAG, "release audioRecord");
                try {
                    record.release();
                } catch (Throwable e) {
                    Log.e(TAG, "release audioRecord error", e);
                }
            }
        } finally {
            recordLock_.writeLock().unlock();
        }

        if (wasActive) {
            MicStats.onClosed();
            HondaConnectManager hondaManager = hondaManager();
            if (hondaManager != null) {
                hondaManager.stopMicSession();
            }
        }

        if (Log.isDebug()) Log.d(TAG, "stop done");
    }

}
