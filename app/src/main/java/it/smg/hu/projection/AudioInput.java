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
    private MicOpener current_;
    private final boolean localTest_;
    private volatile String failure_ = "";

    String failure() {
        return failure_;
    }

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

    public AudioInput() {
        this(false);
    }

    AudioInput(boolean localTest) {
        localTest_ = localTest;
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
        // Channel negotiation needs only the transport sizes. Query the
        // sound server once, inside the bounded opening, when audio is requested.
        if (sampleRate_ <= 0 || (channelConfig_ != 1 && channelConfig_ != 2)
                || sampleSizeFromInt(sampleSize_) == AudioFormat.ENCODING_INVALID) return false;
        final int frameBytes = Math.max(1, channelConfig_) * Math.max(1, sampleSize_ / 8);
        pieceBytes_ = Math.max(frameBytes, sampleRate_ * PIECE_MS / 1000 * frameBytes);
        // What the session reads at once (its buffer): all that may wait in
        // the queue, so one message catches up after a slow send.
        bufferSize_ = Math.max(pieceBytes_, sampleRate_ * MAX_WAIT_MS / 1000 * frameBytes);
        if (Log.isInfo()) Log.i(TAG, "open: pieces " + pieceBytes_ + " B, reads up to " + bufferSize_ + " B");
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
        final int start = buffer.position();
        int taken;
        try {
            final long deadline = SystemClock.uptimeMillis() + MicOpener.OPEN_TIMEOUT_MS;
            do {
                taken = queue.take(buffer, TAKE_WAIT_MS);
            } while (taken == 0 && isActive_ && queue_ == queue && SystemClock.uptimeMillis() < deadline);
            if (taken == 0 && isActive_ && queue_ == queue) {
                Log.e(TAG, "capture timed out waiting for PCM");
                // Let the native service thread return even if a driver
                // takes time to leave read(). Keep ownership until release.
                synchronized (this) {
                    if (queue_ == queue) {
                        failure_ = "PCM timeout";
                        final AudioRecord stalled = audioRecord_;
                        new Thread(() -> abandon(stalled, "PCM timeout"), "ODA-MicClose").start();
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        } finally {
            buffer.position(start);
        }
        if (taken <= 0 || queue_ != queue) {
            return -1;
        }
        if (it.smg.hu.BuildConfig.DEBUG || it.smg.hu.config.DriveTrace.enabled()) {
            MicStats.onRead(buffer, taken, sampleSize_ == 16);
            MicStats.onTaken(SystemClock.uptimeMillis() - queue.lastTakenAt(), queue.dropped());
        }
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
        final EchoCanceller.Session echo;
        synchronized (this) {
            // A delayed thread from a closed recorder must never evict a
            // new call's AEC session.
            if (!isActive_ || audioRecord_ != record) return;
            echo = openEchoCanceller();
        }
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
        int filled = 0;
        try {
            while (true) {
                final int count;
                final long readAt = it.smg.hu.BuildConfig.DEBUG ? SystemClock.uptimeMillis() : 0;
                recordLock_.readLock().lock();
                try {
                    if (!isActive_ || audioRecord_ != record) {
                        return;
                    }
                    count = record.read(captured, filled, captured.length - filled);
                } catch (IllegalStateException e) {
                    if (isActive_) {
                        Log.e(TAG, "AudioRecord read failed", e);
                        MicStats.onReadError();
                    }
                    return;
                } finally {
                    recordLock_.readLock().unlock();
                }
                if (count < 0) {
                    if (isActive_) {
                        MicStats.onReadError();
                    }
                    return;
                }
                if (count == 0) {
                    // Nothing and no error: do not spin on it.
                    SystemClock.sleep(5);
                    continue;
                }
                wake_.onRead(sleptMs());
                // Short reads are legal. Never let a sub-frame tail bypass AEC.
                filled += count;
                if (filled < captured.length) continue;
                final int read = filled;
                filled = 0;
                final long now = SystemClock.uptimeMillis();
                if (it.smg.hu.BuildConfig.DEBUG && now - readAt >= BLOCK_WAIT_MS) {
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
                    if (Log.isInfo()) Log.i(TAG, "capture: " + captures + ", nonzero PCM=" + sounded);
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
                    if (it.smg.hu.BuildConfig.DEBUG) MicStats.onStereo(recorded, length);
                    length = MicChannels.toMono(recorded, length, pick, piece);
                }
                // At the Honda's low capture level the Speex post-filter can
                // suppress the driver too. Give it up to 12 dB of the chosen
                // gain and leave any additional boost until after cancellation.
                final int before = echo != null ? Math.min(12, gainDb) : 0;
                if (before > 0) MicGain.apply(piece, length, before);
                if (echo != null) echo.process(piece, length);
                if (gainDb > before && sampleSize_ == 16) {
                    MicGain.apply(piece, length, gainDb - before);
                }
                queue.put(piece, length, now);
            }
        } finally {
            if (echo != null) {
                echo.close();
            }
            if (isActive_ && audioRecord_ == record) abandon(record, "read ended");
            queue.close();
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
    private MicOpener.Outcome openRecord(Microphone mic, int rate, int channels, int factor) {
        final int minBuffer = AudioRecord.getMinBufferSize(rate, channels2num(channels), sampleSizeFromInt(sampleSize_));
        if (minBuffer <= 0) {
            return MicOpener.Outcome.failed("min buffer " + minBuffer + " at " + rate);
        }
        if (mic.cancelled()) return MicOpener.Outcome.failed("cancelled");
        final int buffer = MicOpener.recordBufferBytes(minBuffer);
        AudioRecord record = null;
        boolean started = false;
        try {
            if (Log.isInfo()) Log.i(TAG, "creating AudioRecord source=" + sourceType_ + " rate=" + rate
                    + " channels=" + channels + " buffer=" + buffer);
            record = new AudioRecord(sourceType_, rate, channels2num(channels), sampleSizeFromInt(sampleSize_), buffer);
            if (record.getState() != AudioRecord.STATE_INITIALIZED) return MicOpener.Outcome.failed("init");
            if (mic.cancelled()) return MicOpener.Outcome.failed("cancelled");
            if (Log.isInfo()) Log.i(TAG, "starting AudioRecord");
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                return MicOpener.Outcome.failed("state " + record.getRecordingState());
            }
            started = true;
            return MicOpener.Outcome.recording(new Recorder(record, factor));
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid AudioRecord configuration", e);
            return MicOpener.Outcome.failed("config");
        } catch (IllegalStateException e) {
            Log.e(TAG, "Unable to start recording", e);
            return MicOpener.Outcome.failed("start");
        } finally {
            if (!started && record != null) release(record);
        }
    }

    /** The microphone and the sound server, for MicOpener. */
    private final class Microphone implements MicOpener.Device {
        private final int channels_;
        private final int fastFactor_;
        /** Set by the first opening: asked at 48 kHz, the Honda refused. */
        volatile String fastRefusal_ = "";

        final HondaConnectManager honda = hondaManager();
        final int generation;
        String voiceMode = "off";

        Microphone(int channels, int fastFactor, int generation) {
            this.generation = generation;
            channels_ = channels;
            fastFactor_ = fastFactor;
        }

        @Override
        public String prepare() {
            if (honda != null) {
                voiceMode = honda.startMicSessionAndWait(VOICE_MODE_WAIT_MS, localTest_);
            }
            MicStats.onVoiceMode(voiceMode);
            if (Log.isInfo()) Log.i(TAG, "voice mode before capture: " + voiceMode);
            return voiceMode;
        }

        @Override
        public void finish() {
            if (honda != null && !"off".equals(voiceMode)) honda.stopMicSession();
        }

        @Override
        public boolean cancelled() {
            return stops_.get() != generation || MicOpener.APP.pending() || (localTest_ && MicCheck.yielding());
        }

        @Override
        public MicOpener.Outcome open() {
            if (fastFactor_ > 1 && fastRefusal_.isEmpty()) {
                final MicOpener.Outcome fast = openRecord(this, sampleRate_ * fastFactor_, channels_, fastFactor_);
                if (fast.recorder != null) {
                    return fast;
                }
                fastRefusal_ = fast.failure;
                if (cancelled() || fast.failure.startsWith("state")) return fast;
            }
            return openRecord(this, sampleRate_, channels_, 1);
        }

        @Override
        public void close(Object recorder) {
            final AudioRecord record = ((Recorder) recorder).record;
            try {
                record.stop();
            } catch (RuntimeException ignored) {
            } finally {
                AudioInput.release(record);
            }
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
    private synchronized void abandon(AudioRecord record, String why) {
        if (record == null || audioRecord_ != record) return;
        failure_ = why;
        closeRecording(false);
        MicStats.onOpenFailed(why);
        UserNotice.show(R.string.mic_capture_failed);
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

        final int stopsBefore = stops_.get();
        failure_ = "";
        if (!localTest_) MicCheck.giveWayTo(this);
        if (stopsBefore != stops_.get()) return false;
        if (MicOpener.APP.pending()) {
            failure_ = "open pending";
            return false;
        }

        // The source and the gain are read at each opening, so a change is
        // tried at the next Siri or call without reconnecting.
        sourceType_ = settings_.audio.micSource();
        gainDb_ = MicGain.valid(settings_.audio.micGainDb());
        MicStats.configure(sourceType_, sampleRate_, channelConfig_, sampleSize_);
        if (pieceBytes_ <= 0 && !open()) {
            // The session always opens before it starts; without the sizes there is nothing to record into.
            failure_ = "sizes";
            MicStats.onOpenFailed(failure_);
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
            failure_ = "sound server not answering";
            MicStats.onOpenFailed(failure_);
            Log.e(TAG, "the microphone is not opened: the sound server does not answer (" + AudioGate.app().describe() + ")");
            StuckReport.tell();
            return false;
        }
        final Microphone microphone = new Microphone(channels, fastCaptureFactor(), stopsBefore);
        final MicOpener opener = new MicOpener(microphone, MicOpener.APP, MicOpener.OPEN_TIMEOUT_MS);
        final MicOpener.Result opened = opener.open();
        if (!microphone.fastRefusal_.isEmpty()) MicStats.onFastCaptureRefused(microphone.fastRefusal_);
        if (opened.recorder == null) {
            failure_ = opened.describe();
            Log.e(TAG, "microphone open failed: " + failure_);
            if (stopsBefore == stops_.get() && !"cancelled".equals(opened.failure) && !"input busy".equals(opened.failure)) {
                MicStats.onOpenFailed(failure_, opened.stuck);
                UserNotice.show(opened.stuck ? R.string.mic_blocked_toast : R.string.mic_open_failed);
            }
            return false;
        }
        final Recorder started = (Recorder) opened.recorder;
        synchronized (this) {
            // Publish the recorder and its owner atomically with respect to stop().
            if (microphone.cancelled()) {
                try {
                    microphone.close(started);
                } finally {
                    opener.finish();
                }
                return false;
            }
            final MicQueue queue = new MicQueue(pieceBytes_, Math.max(1, MAX_WAIT_MS / PIECE_MS));
            current_ = opener;
            audioRecord_ = started.record;
            queue_ = queue;
            isActive_ = true;
            wake_.onStart(sleptMs());
            MicStats.onCaptureRate(sampleRate_ * started.factor);
            MicStats.onOpened(opened.describe());
            MicStats.onPieces(PIECE_MS);
            VoiceHold.microphone(true);
            new Thread(() -> recordLoop(started.record, queue, started.factor, channels, pick), "ODA-Mic").start();
        }
        final long took = SystemClock.uptimeMillis() - startedAt;
        MicStats.onAnswer(answeredFirst_, took);
        if (Log.isInfo()) {
            Log.i(TAG, "start done in " + took + " ms"
                    + (opened.describe().isEmpty() ? "" : " (" + opened.describe() + ")") + ", voice mode " + microphone.voiceMode
                    + (answeredFirst_ ? ", answered first" : ""));
        }
        return true;
    }

    @Keep
    @Override
    public synchronized void stop() {
        closeRecording(true);
    }

    private void closeRecording(boolean waitForWake) {
        if (Log.isInfo()) Log.i(TAG, "stop -> isActive= " + isActive_);
        final long stoppedAt = SystemClock.uptimeMillis();

        stops_.incrementAndGet();
        if (audioRecord_ == null) return;
        if (waitForWake && !wake_.awake(sleptMs())) {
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
        final AudioRecord record = audioRecord_;
        try {
            record.stop();
        } catch (RuntimeException e) {
            Log.e(TAG, "stop audioRecord error", e);
        }
        // A read holds the shared lock only around the native call. Stop
        // wakes it before release frees Android 4.0's native buffers.
        recordLock_.writeLock().lock();
        try {
            audioRecord_ = null;
            queue_ = null;
            release(record);
        } finally {
            recordLock_.writeLock().unlock();
        }
        VoiceHold.microphone(false);
        MicStats.onClosed();
        current_.finish();
        current_ = null;
        if (Log.isInfo()) Log.i(TAG, MicStats.report());
        if (Log.isInfo()) Log.i(TAG, "stop done in " + (SystemClock.uptimeMillis() - stoppedAt) + " ms");
    }

}
