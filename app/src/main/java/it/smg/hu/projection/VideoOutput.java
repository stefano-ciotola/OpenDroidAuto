package it.smg.hu.projection;

import android.view.SurfaceView;

import java.lang.ref.WeakReference;

import it.smg.hu.config.Settings;
import it.smg.libs.common.Log;

public abstract class VideoOutput extends it.smg.libs.aasdk.projection.VideoOutput {

    protected final Settings settings_;

    protected SurfaceView surfaceView_;

    /** The output of the running session, for the statistics overlay. */
    // VideoService owns the session. Diagnostics must never retain its SurfaceView.
    private static volatile WeakReference<VideoOutput> active_ = new WeakReference<>(null);
    private static volatile Runnable restartRequester_;

    /**
     * Set by the service: restarts the video, focus released and gained
     * again, as when the projection comes back to the front. The phone or
     * box then sends the stream again from a keyframe.
     */
    public static void setRestartRequester(Runnable requester) {
        restartRequester_ = requester;
    }

    protected static void requestRestart() {
        final Runnable requester = restartRequester_;
        if (requester != null) {
            requester.run();
        }
    }

    /**
     * Statistics of the running video output, or null when there is none or it
     * does not collect any. Cheap and non-blocking, safe on the UI thread.
     */
    public static String activeStatsReport() {
        VideoOutput output = active_.get();
        return output == null ? null : output.statsReport();
    }

    /** True while a projection session has a video output running. */
    public static boolean sessionActive() {
        return active_.get() != null;
    }

    protected static void setActive(VideoOutput output) {
        active_ = new WeakReference<>(output);
    }

    protected static void clearActive(VideoOutput output) {
        final WeakReference<VideoOutput> session = active_;
        if (session.get() == output) {
            session.clear();
        }
    }

    protected String statsReport() {
        return null;
    }

    public VideoOutput(SurfaceView surfaceView){
        surfaceView_ = surfaceView;

        settings_ = Settings.instance();

        fps_ = fpsFromSettings(settings_.video.fps());
        resolution_ = settings_.video.resolution();
        dpi_ = settings_.video.dpi();

        String margin = settings_.video.margin();
        try {
            if (margin != null && !margin.trim().isEmpty()) {
                String[] values = margin.split(",");
                if (values.length == 2) {
                    margin_ = new Rect(Integer.parseInt(values[0]), Integer.parseInt(values[1]));
                }
            }
        } catch (Exception e){
            Log.e(tag(), "error on load margin (" + margin + ")", e);
            margin_ = new Rect(0,0);
        }
    }

    protected int fpsFromSettings(int fps){
        switch (fps){
            case 2:
                return 60;
            case 1:
            default:
                return 30;
        }
    }

//    @Override
//    public int getVideoFPS() {
//        return fps_;
//    }
//
//    @Override
//    public int getVideoResolution() {
//        return resolution_;
//    }
//
//    @Override
//    public int getScreenDPI() {
//        return dpi_;
//    }
//
//    @Override
//    public Rect getVideoMargins() {
//        return margin_;
//    }

    protected abstract String tag();
}
