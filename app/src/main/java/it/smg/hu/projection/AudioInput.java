package it.smg.hu.projection;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.Keep;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.manager.HondaPlatform;
import it.smg.hu.ui.UserNotice;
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
    /** When /proc/asound is read for what the kernel granted the capture (statistics). */
    private static final long ALSA_READ_AFTER_MS = 500;

    private final Settings settings_;
    private final ReentrantReadWriteLock recordLock_ = new ReentrantReadWriteLock();

    private volatile AudioRecord audioRecord_;
    private volatile boolean isActive_;
    private volatile MicQueue queue_;
    /** AudioRecord's minimum buffer, for its own buffer. */
    private int minBuffer_;
    /**
     * Counts the stop() calls: an opening can take seconds when the Honda's
     * sound server stumbles (MicOpener), and the session may end meanwhile
     * from another thread. One that finds a stop came while it was opening
     * closes what it opened.
     */
    private final AtomicInteger stops_ = new AtomicInteger();
    /** What answersFirst() last told the native side, for the statistics. */
    private volatile boolean answeredFirst_;
    /** The gain of this opening, dB (MicGain; Impostazioni > Prove). */
    private volatile int gainDb_;
    private int pieceBytes_;
    /** Whether the recording has read since the head unit last woke up (stop() waits for that). */
    private final WakeWatch wake_ = new WakeWatch();
    /** How long stop() gives the reads to wake the microphone's device after a wake-up of the head unit. */
    private static final long WAKE_WAIT_MS = 600;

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
    private void recordLoop(AudioRecord record, MicQueue queue, int factor, int channels, int pick) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        final byte[] piece = new byte[pieceBytes_];
        final int gainDb = gainDb_;
        // The echo canceller, when asked for (Avanzate > Honda): opened and
        // closed by this thread, the only one that uses it.
        final EchoCanceller.Session echo = openEchoCanceller();
        // Both channels recorded while Android Auto gets one: twice the bytes,
        // then each one's level for the statistics and the one picked (MicChannels).
        final int sendChannels = Math.max(1, channelConfig_);
        final boolean toMono = channels == 2 && sendChannels == 1;
        final int recordedBytes = toMono ? pieceBytes_ * 2 : pieceBytes_;
        final byte[] recorded = toMono ? new byte[recordedBytes] : piece;
        // Recorded faster than it is sent: read factor times as much, then bring it down.
        final byte[] captured = factor > 1 ? new byte[recordedBytes * factor] : recorded;
        final Decimator decimator = factor > 1 ? new Decimator(factor, channels) : null;
        // What the kernel granted the capture, once it has settled.
        final long alsaAt = SystemClock.uptimeMillis() + ALSA_READ_AFTER_MS;
        boolean alsaRead = false;
        // Anything but digital silence since the recording began: what tells
        // the microphone from the device beside it, which gives only zeros.
        boolean sounded = false;
        // The Honda hands the microphone over one ALSA period at a time (its HAL
        // asks 256 frames, 16 ms, at 16 kHz; what the kernel grants shows in the
        // statistics, mic-hw): a read that had to wait marks one arriving.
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
                wake_.onRead(sleptMs());
                if (now - readAt >= BLOCK_WAIT_MS) {
                    if (lastBlockAt > 0) {
                        MicStats.onBlock(now - lastBlockAt);
                    }
                    lastBlockAt = now;
                }
                if (!sounded && !alsaRead) {
                    sounded = MicChannels.anySound(captured, read);
                }
                if (!alsaRead && now >= alsaAt) {
                    alsaRead = true;
                    final String captures = MicChannels.openCaptures();
                    MicStats.onAlsa(captures);
                    if (HondaPlatform.isAvailable() && MicChannels.onFallback(captures)) {
                        if (!sounded) {
                            // Not the microphone: the Honda's driver found it
                            // taken and opened the device beside it, which has
                            // none and keeps the voice's output from opening at
                            // its own rate (17 December 2026: silence one way, a
                            // voice three times too slow the other). Ended at once.
                            Log.e(TAG, "recording on the device without a microphone (" + captures + "), nothing but zeros: closed");
                            abandon(record, "no microphone device");
                            return;
                        }
                        // That device is open, but this recording carries
                        // sound, which that device never gives: it is on
                        // the microphone and stays.
                        if (Log.isWarn()) Log.w(TAG, "the device without a microphone is open (" + captures + "), but this recording carries sound: kept");
                    }
                }
                int length = decimator != null ? decimator.process(captured, read, recorded) : read;
                if (length <= 0) {
                    continue;
                }
                if (toMono) {
                    MicStats.onStereo(recorded, length);
                    length = MicChannels.toMono(recorded, length, pick, piece);
                }
                if (echo != null) {
                    // Takes what JazzPlay is playing out of the piece, in
                    // place; on any trouble it leaves the piece as it is.
                    echo.process(piece, length);
                }
                if (gainDb != 0 && sampleSize_ == 16) {
                    // After the echo canceller, which wants the sound as it came.
                    MicGain.apply(piece, length, gainDb);
                }
                queue.put(piece, length, now);
            }
        } finally {
            queue.close();
            if (echo != null) {
                echo.close();
            }
        }
    }

    /**
     * The echo canceller for this opening of the microphone, or null: the
     * option is off, or it cannot run here (the statistics say why). Never
     * throws: a call must go on without it.
     */
    private EchoCanceller.Session openEchoCanceller() {
        try {
            if (!settings_.audio.micEchoCancel()) {
                MicStats.onEcho("");
                return null;
            }
            final EchoCanceller canceller = EchoCanceller.app();
            final EchoCanceller.Session session = canceller.open(EchoCanceller.speex(), new EchoCanceller.DelayStore() {
                @Override
                public int delayMs() {
                    return settings_.audio.micEchoDelayMs();
                }

                @Override
                public void delayMs(int delayMs) {
                    settings_.audio.micEchoDelayMs(delayMs);
                }
            }, sampleRate_, Math.max(1, channelConfig_), sampleSize_);
            MicStats.onEcho(session != null ? session.describe() : "aec OFF: " + canceller.refusal());
            if (Log.isInfo()) Log.i(TAG, session != null ? "echo canceller on" : "echo canceller off: " + canceller.refusal());
            return session;
        } catch (Throwable e) {
            Log.e(TAG, "the echo canceller did not open", e);
            MicStats.onEcho("aec OFF: open " + e.getClass().getSimpleName());
            return null;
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

    /** A recorder that is recording, and how many times faster than Android Auto's rate. */
    private static final class Recorder {
        final AudioRecord record;
        final int factor;

        Recorder(AudioRecord record, int factor) {
            this.record = record;
            this.factor = factor;
        }
    }

    /**
     * An AudioRecord at this rate, recording, or why the Honda refuses it
     * ("config", "init", "start", "state 1"...), with nothing left open.
     * Called on MicOpener's thread: the start may never return.
     */
    private MicOpener.Outcome openRecord(int rate, int channels, int factor) {
        final int minBuffer = AudioRecord.getMinBufferSize(rate, channels2num(channels), sampleSizeFromInt(sampleSize_));
        if (minBuffer <= 0) {
            return MicOpener.Outcome.failed("min buffer " + minBuffer + " at " + rate);
        }
        final int sampleBytes = Math.max(1, sampleSize_ / 8);
        final int bigBuffer = MicOpener.recordBufferBytes(minBuffer, rate, channels, sampleBytes);
        AudioRecord record = null;
        int buffer = bigBuffer;
        try {
            record = new AudioRecord(sourceType_, rate, channels2num(channels), sampleSizeFromInt(sampleSize_), buffer);
            if (record.getState() != AudioRecord.STATE_INITIALIZED && bigBuffer > minBuffer * 4) {
                // Not with the big buffer (no memory for it in the sound
                // server?): the size it always had.
                release(record);
                buffer = minBuffer * 4;
                record = new AudioRecord(sourceType_, rate, channels2num(channels), sampleSizeFromInt(sampleSize_), buffer);
            }
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid AudioRecord configuration at " + rate + " Hz", e);
            if (record != null) {
                release(record);
            }
            return MicOpener.Outcome.failed("config");
        }
        if (Log.isDebug()) Log.d(TAG, "State: " + record.getState() + ", recording state: " + record.getRecordingState());
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            release(record);
            return MicOpener.Outcome.failed("init");
        }
        try {
            record.startRecording();
        } catch (IllegalStateException e) {
            Log.e(TAG, "Unable to start microphone recording at " + rate + " Hz", e);
            release(record);
            return MicOpener.Outcome.failed("start");
        }
        if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            final String why = "state " + record.getRecordingState();
            Log.e(TAG, "wrong recording " + why + " at " + rate + " Hz");
            try {
                record.stop();
            } catch (IllegalStateException ignored) {
            }
            release(record);
            return MicOpener.Outcome.failed(why);
        }
        if (Log.isInfo()) Log.i(TAG, "recording at " + rate + " Hz, " + channels + " ch, buffer " + buffer + " B");
        return MicOpener.Outcome.recording(new Recorder(record, factor));
    }

    /** The microphone and the sound server, for MicOpener. */
    private final class Microphone implements MicOpener.Device {
        private final int channels_;
        private final int fastFactor_;
        /** Set by the first opening: asked at 48 kHz, the Honda refused. */
        volatile String fastRefusal_ = "";

        Microphone(int channels, int fastFactor) {
            channels_ = channels;
            fastFactor_ = fastFactor;
        }

        @Override
        public MicOpener.Outcome open() {
            if (fastFactor_ > 1 && fastRefusal_.isEmpty()) {
                final MicOpener.Outcome fast = openRecord(sampleRate_ * fastFactor_, channels_, fastFactor_);
                if (fast.recorder != null) {
                    return fast;
                }
                fastRefusal_ = fast.failure;
            }
            return openRecord(sampleRate_, channels_, 1);
        }

        @Override
        public void close(Object recorder) {
            final AudioRecord record = ((Recorder) recorder).record;
            try {
                record.stop();
            } catch (IllegalStateException ignored) {
            }
            AudioInput.release(record);
        }

        @Override
        public void pause(long ms) {
            SystemClock.sleep(ms);
        }
    }

    private static void release(AudioRecord record) {
        try {
            record.release();
        } catch (Throwable ignored) {
        }
    }

    /** How far the clock that stops while the head unit sleeps is behind the one that does not: it grows by each sleep. */
    private static long sleptMs() {
        return SystemClock.elapsedRealtime() - SystemClock.uptimeMillis();
    }

    /**
     * Ends a recording from its own thread (it turned out not to be on the
     * microphone). What stop() does, without waiting for this thread: the
     * session's next read finds the microphone closed, and its own stop,
     * when it comes, finds nothing left to close.
     */
    private void abandon(AudioRecord record, String why) {
        stops_.incrementAndGet();
        boolean mine = false;
        recordLock_.writeLock().lock();
        try {
            if (audioRecord_ == record) {
                mine = true;
                isActive_ = false;
                audioRecord_ = null;
                queue_ = null;
            }
        } finally {
            recordLock_.writeLock().unlock();
        }
        if (!mine) {
            // stop() got there first and is closing it.
            return;
        }
        try {
            record.stop();
        } catch (IllegalStateException e) {
            Log.e(TAG, "stop audioRecord error", e);
        }
        release(record);
        VoiceHold.microphone(false);
        MicStats.onClosed();
        MicStats.onOpenFailed(why, true);
        final HondaConnectManager hondaManager = hondaManager();
        if (hondaManager != null) {
            hondaManager.stopMicSession();
        }
        UserNotice.show(R.string.mic_blocked_toast);
    }

    /** The gain of the current (or last) opening, dB. */
    int gainDb() {
        return gainDb_;
    }

    /**
     * Whether the phone is answered before the microphone is opened or closed
     * (Avanzate > Honda, a test): asked by the native side at each request.
     */
    @Keep
    @Override
    public boolean answersFirst() {
        boolean first = false;
        try {
            first = settings_.audio.micAnswerFirst();
        } catch (RuntimeException e) {
            if (Log.isWarn()) Log.w(TAG, "answer-first setting not read", e);
        }
        answeredFirst_ = first;
        return first;
    }

    @Keep
    @Override
    public boolean start() {
        // Unless it was answered first, Android Auto gets its answer when
        // this returns: how long that took is logged and shown (MicStats), to
        // see whether the phone keeps a voice waiting for it.
        final long startedAt = SystemClock.uptimeMillis();
        if (audioRecord_ != null) {
            stop();
        }

        // The phone comes before a test of the microphone that is recording (MicCheck).
        MicCheck.giveWayTo(this);

        // The source and the gain are read at each opening, so a change is
        // tried at the next Siri or call without reconnecting.
        sourceType_ = settings_.audio.micSource();
        gainDb_ = MicGain.valid(settings_.audio.micGainDb());
        MicStats.configure(sourceType_, sampleRate_, channelConfig_, sampleSize_);
        if (pieceBytes_ <= 0 && !open()) {
            // The session always opens before it starts; without the sizes there is nothing to record into.
            MicStats.onOpenFailed("sizes");
            return false;
        }

        // At 48 kHz when asked (Avanzate > Honda) and Android Auto's rate divides
        // it, a test: the capture hardware stays at 16 kHz (asound.conf), so it
        // can only help if the kernel's minimum period is counted in frames; the
        // statistics (hw, mic-hw) tell. The recording thread brings it back down
        // (Decimator). Refused, it records at Android Auto's own rate, as before.
        // Both channels when asked which one to send (Avanzate > Honda), or when
        // Android Auto was told stereo; otherwise mono, ALSA averaging them.
        final int pick = channelConfig_ == 2 ? MicChannels.BOTH : settings_.audio.micChannel();
        final int channels = channelConfig_ == 2 || pick != MicChannels.MONO ? 2 : 1;
        // A sound server that has stopped answering (AudioGate) would only
        // get one more call that waits in it.
        if (AudioGate.app().stuck()) {
            MicStats.onOpenFailed("sound server not answering");
            Log.e(TAG, "the microphone is not opened: the sound server does not answer (" + AudioGate.app().describe() + ")");
            StuckReport.tell();
            stop();
            return false;
        }
        // Opened under watch: on this head unit a start can hang for ever, or
        // be refused because one that hung earlier is still there (MicOpener).
        final int stopsBefore = stops_.get();
        final Microphone microphone = new Microphone(channels, fastCaptureFactor());
        final MicOpener.Result opened = new MicOpener(microphone).open();
        if (!microphone.fastRefusal_.isEmpty()) {
            MicStats.onFastCaptureRefused(microphone.fastRefusal_);
        }
        if (opened.recorder == null) {
            MicStats.onOpenFailed(opened.describe(), opened.stuck);
            Log.e(TAG, "the microphone did not open: " + opened.describe());
            if (opened.stuck || MicOpener.worthRetrying(opened.failure)) {
                // Hung, or refused twice (a recording that hung earlier is
                // still there): nothing but a restart of the head unit is
                // left, and without a word the calls would just be mute.
                UserNotice.show(R.string.mic_blocked_toast);
            }
            stop();
            return false;
        }
        if (stops_.get() != stopsBefore) {
            // Closed while it was opening (the session ended): nobody is left to close this one.
            if (Log.isWarn()) Log.w(TAG, "the microphone was closed while it opened");
            microphone.close(opened.recorder);
            return false;
        }
        final AudioRecord record = ((Recorder) opened.recorder).record;
        final int factor = ((Recorder) opened.recorder).factor;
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
        wake_.onStart(sleptMs());
        MicStats.onOpened(opened.describe());
        MicStats.onPieces(PIECE_MS);
        // Siri is listening (or a call is on): the voice channel stays open for its answer.
        VoiceHold.microphone(true);
        final AudioRecord started = record;
        final int captureFactor = factor;
        final Thread recorder = new Thread(() -> recordLoop(started, queue, captureFactor, channels, pick), "ODA-Mic");
        recorder.start();

        // The Honda's voice mode (Avanzate > Honda, off by default) only now,
        // with the recording running, as the original app did. Switched on
        // before it (5 to 17 December) the Honda's sound chip was changing
        // mode while the recording started, the first reads brought nothing
        // and the start could hang for good. A recording that is already
        // running just loses a moment of sound.
        final HondaConnectManager hondaManager = hondaManager();
        String voiceMode = "none";
        if (hondaManager != null) {
            voiceMode = hondaManager.startMicSessionAndWait(VOICE_MODE_WAIT_MS);
            MicStats.onVoiceMode(voiceMode);
            if (stops_.get() != stopsBefore) {
                // Closed in the meantime: that stop came before the voice mode was on.
                hondaManager.stopMicSession();
            }
        } else {
            MicStats.onVoiceMode("off");
        }
        final long took = SystemClock.uptimeMillis() - startedAt;
        MicStats.onAnswer(answeredFirst_, took);
        if (Log.isInfo()) {
            Log.i(TAG, "start done in " + took + " ms"
                    + (opened.describe().isEmpty() ? "" : " (" + opened.describe() + ")") + ", voice mode " + voiceMode
                    + (answeredFirst_ ? ", answered first" : ""));
        }
        return true;
    }

    @Keep
    @Override
    public void stop() {
        if (Log.isInfo()) Log.i(TAG, "stop -> isActive= " + isActive_);
        final long stoppedAt = SystemClock.uptimeMillis();

        stops_.incrementAndGet();
        boolean wasActive = isActive_;
        if (wasActive && audioRecord_ != null && !wake_.awake(sleptMs())) {
            // The head unit slept with this recording open and has only just
            // woken up. Closed before a read has woken its device, the
            // Honda's driver does not close the device, it loses it
            // (WakeWatch): the recording thread is given a moment to read.
            final long deadline = SystemClock.uptimeMillis() + WAKE_WAIT_MS;
            while (!wake_.awake(sleptMs()) && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(25);
            }
            if (Log.isWarn()) {
                Log.w(TAG, wake_.awake(sleptMs()) ? "closing after a wake-up of the head unit: waited for the microphone to read again"
                        : "closing after a wake-up of the head unit: the microphone has not read again");
            }
        }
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

        VoiceHold.microphone(false);
        if (wasActive) {
            MicStats.onClosed();
            HondaConnectManager hondaManager = hondaManager();
            if (hondaManager != null) {
                hondaManager.stopMicSession();
            }
        }

        if (Log.isInfo()) Log.i(TAG, "stop done in " + (SystemClock.uptimeMillis() - stoppedAt) + " ms");
    }

}
