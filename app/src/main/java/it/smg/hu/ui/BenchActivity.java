package it.smg.hu.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import it.smg.hu.R;
import it.smg.hu.config.ODALog;
import it.smg.hu.config.Settings;
import it.smg.hu.projection.VideoOutput;
import it.smg.libs.common.Log;
import it.smg.libs.omxvideocodec.OMXVideoCodec;

/**
 * Decoder test bench: replays the latest recorded session (Video > Record the
 * video stream) through each decoder configuration in turn, with the original
 * timing and without the phone, and shows one line of results per
 * configuration: frames shown and latency (average, median, 95th percentile,
 * maximum). The table is saved next to the recording as bench-<time>.txt.
 */
public class BenchActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG = "BenchActivity";

    // Each configuration replays at most this much of the recording.
    private static final long REPLAY_LIMIT_MS = 20000L;
    // After the last message, time for the decoder to show what it holds.
    private static final long DRAIN_MS = 1500L;
    // Between configurations, time for the decoder to be released.
    private static final long PAUSE_MS = 1500L;

    private static final int BASE = OMXVideoCodec.OPTION_ONE_INPUT_BUFFER | OMXVideoCodec.OPTION_SPS_LOW_LATENCY;
    private static final String[] LABELS = {
            "OMX default", "OMX early-release", "OMX idle-push",
            "OMX nv-lowbuf", "OMX nv-nodpb", "OMX nv-fullframe", "SW OpenH264"};
    private static final int[] OPTIONS = {
            BASE, BASE | OMXVideoCodec.OPTION_EARLY_RELEASE, BASE | OMXVideoCodec.OPTION_IDLE_PUSH,
            BASE | OMXVideoCodec.OPTION_NVIDIA_LOW_BUFFER, BASE | OMXVideoCodec.OPTION_NVIDIA_NO_DPB,
            BASE | OMXVideoCodec.OPTION_NVIDIA_FULL_FRAME, BASE | OMXVideoCodec.OPTION_SOFTWARE};

    private static final Pattern CPU_APP = Pattern.compile("app (\\d+)%");

    private static final class Entry {
        final double arrivalMs;
        final int bytes;
        final long timestampUs;

        Entry(double arrivalMs, int bytes, long timestampUs) {
            this.arrivalMs = arrivalMs;
            this.bytes = bytes;
            this.timestampUs = timestampUs;
        }
    }

    private TextView status_;
    private Thread worker_;
    private volatile boolean stop_;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        SurfaceView surfaceView = new SurfaceView(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        status_ = new TextView(this);
        status_.setTypeface(Typeface.MONOSPACE);
        status_.setTextSize(12f);
        status_.setTextColor(Color.WHITE);
        status_.setBackgroundColor(0xAA000000);
        status_.setPadding(12, 8, 12, 8);
        root.addView(status_, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));
        setContentView(root);

        if (VideoOutput.sessionActive()) {
            status_.setText(R.string.bench_session_active);
            return;
        }
        // The replays are not new recordings: the next session sets it again.
        OMXVideoCodec.setRecordDirectory(null);
        status_.setText(R.string.bench_starting);
        if (Settings.instance().video.surfaceRgbx()) {
            surfaceView.getHolder().setFormat(android.graphics.PixelFormat.RGBX_8888);
        }
        surfaceView.getHolder().addCallback(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Not in the background: the decoder belongs to the projection.
        stop_ = true;
        finish();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, final int width, final int height) {
        if (worker_ != null) {
            return;
        }
        final Surface surface = holder.getSurface();
        worker_ = new Thread(() -> runBench(surface, width, height), "ODA-Bench");
        worker_.start();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        stop_ = true;
        Thread worker = worker_;
        if (worker != null) {
            try {
                worker.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void show(final String text) {
        runOnUiThread(() -> status_.setText(text));
    }

    private void runBench(Surface surface, int width, int height) {
        File index = latestRecording();
        if (index == null) {
            show(getString(R.string.bench_no_recording));
            return;
        }
        File video = new File(index.getParentFile(), index.getName().replace(".idx", ".h264"));
        List<Entry> entries;
        try {
            entries = readIndex(index);
        } catch (IOException e) {
            Log.e(TAG, "cannot read " + index, e);
            show(getString(R.string.bench_no_recording));
            return;
        }
        if (entries.isEmpty() || !video.isFile()) {
            show(getString(R.string.bench_no_recording));
            return;
        }

        final Settings settings = Settings.instance();
        final int fps = settings.video.fps() == 2 ? 60 : 30;
        final double lastMs = entries.get(entries.size() - 1).arrivalMs;
        StringBuilder results = new StringBuilder();
        results.append(String.format(Locale.US, "%s, %d msg, %.1f s, %dx%d\n", video.getName(), entries.size(),
                lastMs / 1000.0, width, height));
        for (int i = 0; i < LABELS.length && !stop_; ++i) {
            show(results + String.format(Locale.US, "\n[%d/%d] %s ...", i + 1, LABELS.length, LABELS[i]));
            String line = runOne(OPTIONS[i], fps, surface, width, height, video, entries);
            results.append(String.format(Locale.US, "%-18s %s\n", LABELS[i], line));
            show(results.toString());
            SystemClock.sleep(PAUSE_MS);
        }
        if (stop_) {
            return;
        }
        File saved = new File(index.getParentFile(), "bench-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt");
        Writer out = null;
        try {
            out = new OutputStreamWriter(new FileOutputStream(saved), "UTF-8");
            out.write(results.toString());
            results.append("\n").append(getString(R.string.bench_saved, saved.getAbsolutePath()));
        } catch (IOException e) {
            Log.w(TAG, "cannot save " + saved, e);
        } finally {
            closeQuietly(out);
        }
        show(results.toString());
    }

    private String runOne(int options, int fps, Surface surface, int width, int height, File video,
                          List<Entry> entries) {
        OMXVideoCodec codec = new OMXVideoCodec(fps, options | OMXVideoCodec.OPTION_STATS);
        codec.setSurface(surface, width, height);
        if (!codec.init()) {
            codec.shutdown();
            return "init failed";
        }
        OMXVideoCodec.benchReset();
        InputStream in = null;
        try {
            in = new BufferedInputStream(new FileInputStream(video), 1 << 16);
            byte[] bytes = new byte[256 * 1024];
            ByteBuffer buffer = ByteBuffer.allocateDirect(bytes.length);
            final long start = SystemClock.uptimeMillis();
            for (Entry entry : entries) {
                if (stop_ || entry.arrivalMs > REPLAY_LIMIT_MS) {
                    break;
                }
                if (entry.bytes > bytes.length) {
                    bytes = new byte[entry.bytes];
                    buffer = ByteBuffer.allocateDirect(entry.bytes);
                }
                if (!readFully(in, bytes, entry.bytes)) {
                    break;
                }
                final long wait = start + (long) entry.arrivalMs - SystemClock.uptimeMillis();
                if (wait > 0) {
                    SystemClock.sleep(wait);
                }
                buffer.clear();
                buffer.put(bytes, 0, entry.bytes);
                buffer.flip();
                codec.mediaDecode(entry.timestampUs, buffer, entry.bytes);
            }
            if (!stop_) {
                SystemClock.sleep(DRAIN_MS);
            }
        } catch (IOException e) {
            Log.w(TAG, "replay failed", e);
        } finally {
            closeQuietly(in);
        }
        String result = OMXVideoCodec.benchResult();
        String report = OMXVideoCodec.statsReport();
        if (report != null) {
            Matcher cpu = CPU_APP.matcher(report);
            if (cpu.find()) {
                result += " | cpu app " + cpu.group(1) + "%";
            }
            if (report.contains("failed") || report.contains("not installed")) {
                result += " | (!) see log";
            }
        }
        codec.shutdown();
        return result;
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }

    private static boolean readFully(InputStream in, byte[] bytes, int length) throws IOException {
        int read = 0;
        while (read < length) {
            int n = in.read(bytes, read, length - read);
            if (n < 0) {
                return false;
            }
            read += n;
        }
        return true;
    }

    private static List<Entry> readIndex(File index) throws IOException {
        List<Entry> entries = new ArrayList<>();
        BufferedReader reader = new BufferedReader(new FileReader(index));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] fields = line.split(",");
                if (fields.length < 3) {
                    continue;
                }
                try {
                    entries.add(new Entry(Double.parseDouble(fields[0]), Integer.parseInt(fields[1]),
                            Long.parseLong(fields[2])));
                } catch (NumberFormatException ignored) {
                    // A line cut off when the car was switched off.
                }
            }
        } finally {
            closeQuietly(reader);
        }
        return entries;
    }

    /** The newest video-*.idx with its .h264, on the USB stick or in the app's storage. */
    private File latestRecording() {
        List<File> folders = new ArrayList<>();
        File base = ODALog.resolveWritableLogBaseDir(new File(Settings.instance().advanced.logDir().trim()));
        if (base != null) {
            folders.add(new File(base, "rec"));
        }
        File own = getExternalFilesDir(null);
        if (own != null) {
            folders.add(new File(own, "rec"));
        }
        File newest = null;
        for (File folder : folders) {
            File[] files = folder.listFiles();
            if (files == null) {
                continue;
            }
            for (File file : files) {
                String name = file.getName();
                if (!name.startsWith("video-") || !name.endsWith(".idx")) {
                    continue;
                }
                File video = new File(folder, name.replace(".idx", ".h264"));
                if (video.isFile() && video.length() > 0
                        && (newest == null || file.lastModified() > newest.lastModified())) {
                    newest = file;
                }
            }
        }
        return newest;
    }
}
