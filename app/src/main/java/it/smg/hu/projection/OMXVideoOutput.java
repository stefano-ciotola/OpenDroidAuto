package it.smg.hu.projection;

import android.view.SurfaceView;

import androidx.annotation.Keep;

import java.io.File;
import java.nio.ByteBuffer;

import it.smg.hu.config.ODALog;
import it.smg.hu.config.Settings;

import it.smg.libs.common.Log;
import it.smg.libs.omxvideocodec.OMXVideoCodec;

public class OMXVideoOutput extends VideoOutput /*implements Runnable*/ {

    private static final String TAG = "OMXVideoOutput";
    // write() runs on a native io_service thread while stop() comes from the
    // session teardown on another thread, so every field they share has to be
    // published safely - otherwise the writer can still see running_ == true and
    // reach into a codec that has already been shut down.
    private final Object lifecycleLock_ = new Object();
    private volatile OMXVideoCodec videoCodec_;

    private int frameSize_;
    private volatile boolean configured_;
    private volatile boolean running_;
    private volatile String surfaceDescription_ = "";

    public OMXVideoOutput(SurfaceView surfaceView){
        super(surfaceView);
        frameSize_ = getFrameSizeFromResolution();
    }

    private int getFrameSizeFromResolution(){
        switch (resolution_){
            case 1: //480p
                return 800*480;
            case 2:
                return 1280*720;
            case 3:
                return 1920*1080;
            case 4:
                return 2560*1440;
            default:
                return -1;
        }
    }

    @Keep
    @Override
    public boolean open() {
        return true;
    }

    @Keep
    @Override
    public boolean init() {
        synchronized (lifecycleLock_) {
            if (surfaceView_ == null || surfaceView_.getHolder() == null) {
                if (Log.isWarn()) Log.w(TAG, "init skipped: surfaceView holder unavailable");
                return false;
            }
            android.view.Surface surface = surfaceView_.getHolder().getSurface();
            if (surface == null || !surface.isValid()) {
                if (Log.isWarn()) Log.w(TAG, "init skipped: surface is not valid");
                return false;
            }
            if (running_ || videoCodec_ != null) {
                stop();
            }
            int options = decoderOptions();
            if (Log.isInfo()) Log.i(TAG, "decoder options 0x" + Integer.toHexString(options));
            OMXVideoCodec.setRecordDirectory(recordDirectory());
            surfaceDescription_ = describeSurface(surfaceView_, settings_.video.surfaceRgbx());
            OMXVideoCodec codec = new OMXVideoCodec(fps_, options);
            codec.setSurface(surface, surfaceView_.getWidth(), surfaceView_.getHeight());
            if (!codec.init()) {
                Log.e(TAG, "OMXVideoCodec init failed");
                codec.shutdown();
                return false;
            }
            videoCodec_ = codec;
            configured_ = true;
            running_ = true;
            setActive(this);
            return true;
        }
    }

    private int decoderOptions() {
        return decoderOptions(settings_);
    }

    /** The decoder options the settings ask for (also for the bench's test screen). */
    public static int decoderOptions(Settings settings) {
        int options = 0;
        if (settings.video.decoderOneInput()) {
            options |= OMXVideoCodec.OPTION_ONE_INPUT_BUFFER;
        }
        if (settings.video.decoderNvidiaLowBuffer()) {
            options |= OMXVideoCodec.OPTION_NVIDIA_LOW_BUFFER;
        }
        if (settings.video.decoderNvidiaNoDpb()) {
            options |= OMXVideoCodec.OPTION_NVIDIA_NO_DPB;
        }
        if (settings.video.decoderNvidiaFullFrame()) {
            options |= OMXVideoCodec.OPTION_NVIDIA_FULL_FRAME;
        }
        if (settings.video.decoderSpsLevel31()) {
            options |= OMXVideoCodec.OPTION_SPS_LEVEL_31;
        }
        if (settings.video.decoderIdlePush()) {
            options |= OMXVideoCodec.OPTION_IDLE_PUSH;
        }
        if (settings.video.decoderEarlyRelease()) {
            options |= OMXVideoCodec.OPTION_EARLY_RELEASE;
        }
        if (settings.video.decoderSoftware()) {
            options |= OMXVideoCodec.OPTION_SOFTWARE;
        }
        if (settings.video.decoderLegacyDrop()) {
            options |= OMXVideoCodec.OPTION_LEGACY_DROP;
        }
        if (settings.video.decoderSpsLowLatency()) {
            options |= OMXVideoCodec.OPTION_SPS_LOW_LATENCY;
        }
        if (settings.video.statsOverlay()) {
            options |= OMXVideoCodec.OPTION_STATS;
        }
        return options;
    }

    /**
     * Where to record the stream: "rec" in the log folder (the USB stick by
     * default), or in the app's own storage when the stick is not there.
     */
    private String recordDirectory() {
        if (!settings_.video.recordStream()) {
            return null;
        }
        File base = ODALog.resolveWritableLogBaseDir(new File(settings_.advanced.logDir().trim()));
        if (base == null && surfaceView_ != null) {
            base = surfaceView_.getContext().getExternalFilesDir(null);
        }
        if (base == null) {
            Log.w(TAG, "no folder to record the stream in");
            return null;
        }
        File directory = new File(base, "rec");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            Log.w(TAG, "cannot create " + directory);
            return null;
        }
        if (Log.isInfo()) Log.i(TAG, "recording the stream in " + directory);
        return directory.getAbsolutePath();
    }

    @Override
    protected String statsReport() {
        if (!running_) {
            return null;
        }
        String report = OMXVideoCodec.statsReport();
        return report == null || report.isEmpty() ? report : report + "\n" + surfaceDescription_;
    }

    // Size of the projection's surface, the format asked for it, and the
    // display's size and pixel format: with 565 gradients show in bands.
    private static String describeSurface(SurfaceView view, boolean rgbx) {
        String text = "surface " + view.getWidth() + "x" + view.getHeight() + (rgbx ? " rgbx" : " default");
        try {
            android.view.Display display = ((android.view.WindowManager) view.getContext()
                    .getSystemService(android.content.Context.WINDOW_SERVICE)).getDefaultDisplay();
            text += " | display " + display.getWidth() + "x" + display.getHeight() + " "
                    + pixelFormatName(display.getPixelFormat());
        } catch (RuntimeException e) {
            text += " | display ?";
        }
        return text;
    }

    private static String pixelFormatName(int format) {
        switch (format) {
            case android.graphics.PixelFormat.RGBA_8888: return "8888";
            case android.graphics.PixelFormat.RGBX_8888: return "x888";
            case android.graphics.PixelFormat.RGB_888: return "888";
            case android.graphics.PixelFormat.RGB_565: return "565";
            case 5: return "bgra8888"; // HAL_PIXEL_FORMAT_BGRA_8888
            default: return "fmt " + format;
        }
    }

    @Keep
    @Override
    public void write(long timestamp, ByteBuffer data) {
        // Read the codec once: stop() can null it out between the guard and the
        // call, which used to be an NPE (or worse, a decode into a codec whose
        // native side was already deleted) on every teardown while frames were
        // still arriving.
        OMXVideoCodec videoCodec = videoCodec_;
        if (configured_ && running_ && videoCodec != null) {
            if (Log.isVerbose()) Log.v(TAG, "video message size: " + data.limit());
            videoCodec.mediaDecode(timestamp, data, data.limit());
        }
    }

    @Keep
    @Override
    public void stop() {
        synchronized (lifecycleLock_) {
            if(Log.isInfo()) Log.i(TAG, "stop");
            clearActive(this);
            if (running_ || videoCodec_ != null) {
                running_ = false;
                configured_ = false;
                OMXVideoCodec videoCodec = videoCodec_;
                videoCodec_ = null;
                if (videoCodec != null) {
                    videoCodec.shutdown();
                }
                if(Log.isInfo()) Log.i(TAG, "deleted");
            }
        }
    }

    @Override
    protected String tag() {
        return TAG;
    }
}
