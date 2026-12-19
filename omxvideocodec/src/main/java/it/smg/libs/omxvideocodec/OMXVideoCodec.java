package it.smg.libs.omxvideocodec;

import android.view.Surface;

import androidx.annotation.Keep;

import java.nio.ByteBuffer;

import it.smg.libs.common.Log;

public class OMXVideoCodec {

    private static final String TAG = "OMXVideoCodec";

    // Decoder options, a bit mask shared with DecoderOptions.h on the native side.
    /** Hand the decoder one input buffer at a time (lower display latency). */
    public static final int OPTION_ONE_INPUT_BUFFER = 1;
    /** All three Nvidia decoder parameters below at once (older builds). */
    public static final int OPTION_NVIDIA_LOW_LATENCY = 1 << 1;
    /** Previous behaviour: flush the backlog after 8 frames / 250 ms and wait for an IDR. */
    public static final int OPTION_LEGACY_DROP = 1 << 2;
    /** Collect per-stage statistics, see {@link #statsReport()}. */
    public static final int OPTION_STATS = 1 << 3;
    /** Rewrite the stream's SPS so the decoder shows each frame as soon as it is decoded. */
    public static final int OPTION_SPS_LOW_LATENCY = 1 << 4;
    /** Nvidia decoder parameter OMX.Nvidia.index.param.uselowbuffer. */
    public static final int OPTION_NVIDIA_LOW_BUFFER = 1 << 5;
    /** Nvidia decoder parameter OMX.Nvidia.index.param.h264disabledpb. */
    public static final int OPTION_NVIDIA_NO_DPB = 1 << 6;
    /** Nvidia decoder parameter OMX.Nvidia.index.param.vdecfullframedata. */
    public static final int OPTION_NVIDIA_FULL_FRAME = 1 << 7;
    /** With the SPS rewrite: raise a declared level below 3.1 to 3.1. */
    public static final int OPTION_SPS_LEVEL_31 = 1 << 8;
    /** Hand the decoder an empty buffer when no frame arrives, so the decoded one is shown at once. */
    public static final int OPTION_IDLE_PUSH = 1 << 9;
    /** Park the decoder's input-done callbacks while no frame waits, so decoded frames come out at once. */
    public static final int OPTION_EARLY_RELEASE = 1 << 10;
    /** Decode with OpenH264 and draw with OpenGL ES 2 instead of the Nvidia decoder. */
    public static final int OPTION_SOFTWARE = 1 << 11;
    /** Software path: ordered dither of one 565 step, for a 16-bit display. */
    public static final int OPTION_DITHER = 1 << 12;
    public static final int OPTION_PACE_30 = 1 << 13;

    private static native void nativeInit();
    private native long nativeSetup();
    private native void nativeSurfaceInit(Object surface, int width, int height);
    private native boolean nativeDecoderInit(int fps, int options);
    private native void nativeDelete();
    private native void nativeConsume(ByteBuffer buf, int len, long t);
    private native void nativeSetSps(ByteBuffer buf, int len);
    private static native String nativeStatsReport();
    private static native void nativeSetRecordDirectory(String directory);
    private static native void nativeBenchReset();
    private static native boolean nativeTakeSoftwareOverload();
    private static native String nativeSoftwareOverloadReason();

    /** True once after the software decoder could not keep up with the stream (read and clear). */
    public static boolean takeSoftwareOverload() {
        return nativeTakeSoftwareOverload();
    }

    /** What the load monitor saw for the last overload ("queue min 14, flushes 1"), or null. */
    public static String softwareOverloadReason() {
        return nativeSoftwareOverloadReason();
    }
    private static native String nativeBenchResult();

    /** Decoder test bench: forget the latencies collected so far (statistics must be on). */
    public static void benchReset() {
        nativeBenchReset();
    }

    /** Decoder test bench: frames shown and latency percentiles since benchReset(). */
    public static String benchResult() {
        return nativeBenchResult();
    }

    /**
     * Folder where the next sessions record the stream, its index and the
     * per-frame measurements; null or empty turns recording off.
     */
    public static void setRecordDirectory(String directory) {
        nativeSetRecordDirectory(directory == null ? "" : directory);
    }

    @Keep
    private long handle_ = 0;

    /** Guards handle_ against decode racing with teardown. */
    private final Object codecLock_ = new Object();

    private Surface surfaceView_;
    private int width_;
    private int height_;
    private final int fps_;
    private final int options_;

    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("common");
        System.loadLibrary("omxvideocodec-jni");

        nativeInit();
    }

    public OMXVideoCodec(int fps, int options){
        handle_ = nativeSetup();
        fps_ = fps;
        options_ = options;
    }

    public void setSurface(Surface surface, int width, int height){
        synchronized (codecLock_) {
            if (handle_ == 0) {
                return;
            }
            surfaceView_ = surface;
            width_ = width;
            height_ = height;
            nativeSurfaceInit(surface, width_, height_);
        }
    }

    public boolean init() {
        synchronized (codecLock_) {
            if (handle_ == 0) {
                return false;
            }
            return nativeDecoderInit(fps_, options_);
        }
    }

    /**
     * Latest statistics report, a few lines of plain text refreshed every two
     * seconds, or null when statistics are off or no window has closed yet.
     * Never blocks on the decoder.
     */
    public static String statsReport() {
        return nativeStatsReport();
    }

    public void shutdown() {
        // Serialised against mediaDecode: frames keep arriving on a native
        // io_service thread while the session is being torn down, and feeding one
        // into a decoder whose native side has just been freed is a use-after-free.
        synchronized (codecLock_) {
            if (handle_ == 0) {
                return;
            }
            nativeDelete();
            if (Log.isVerbose()) Log.v(TAG, "Native deleted");
            handle_ = 0;
        }
    }

    public void mediaDecode(long timestamp, ByteBuffer buf, int len) {
        if (Log.isVerbose()) Log.v(TAG, "mediaDecode");
        synchronized (codecLock_) {
            if (handle_ == 0) {
                return;
            }
            if (isSps(buf)) {
                nativeSetSps(buf, len);
            }
            nativeConsume(buf, len, timestamp);
        }
    }

    private boolean isSps(ByteBuffer buf) {
        // 4-byte Annex B start code plus the NAL header byte. A runt frame used to
        // throw IndexOutOfBounds straight into the native caller, killing the
        // io_service thread that delivered it.
        if (buf.limit() < 5) {
            return false;
        }
        return (buf.get(4) & 0x1f) == 7;
    }
}
