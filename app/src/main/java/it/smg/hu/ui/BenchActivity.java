package it.smg.hu.ui;

import android.app.Activity;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
import it.smg.hu.projection.OMXVideoOutput;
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
    /** Intent extra: what the bench plays, one of the SOURCE_ values. */
    public static final String EXTRA_SOURCE = "source";
    /** The newest recording, through the seven decoder configurations. */
    public static final String SOURCE_RECORDING = "recording";
    /**
     * The reference clips in the APK through the seven configurations: the box's format at 5 fps (a still
     * screen) and 30 fps, then a phone-like one (Constrained Baseline, level 3.1), which also shows what
     * the declared level does to the Nvidia decoder.
     */
    public static final String SOURCE_CLIPS = "clips";
    /** The box clip in a loop with the current settings, its right half covered by the same picture drawn by the app. */
    public static final String SOURCE_COMPARE = "compare";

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
    private String source_ = SOURCE_RECORDING;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        String source = getIntent() != null ? getIntent().getStringExtra(EXTRA_SOURCE) : null;
        if (source != null) {
            source_ = source;
        }
        final boolean compare = SOURCE_COMPARE.equals(source_);
        if (compare) {
            // The drawn half at its best: 8 bits per channel.
            getWindow().setFormat(PixelFormat.RGBA_8888);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        SurfaceView surfaceView = new SurfaceView(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (compare) {
            // The right half of the screen: the clip's pattern drawn as an
            // ordinary picture, pixel for pixel on an 800x480 screen.
            LinearLayout halves = new LinearLayout(this);
            halves.setOrientation(LinearLayout.HORIZONTAL);
            halves.addView(new android.view.View(this), new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            ImageView drawn = new ImageView(this);
            drawn.setScaleType(ImageView.ScaleType.FIT_XY);
            InputStream png = null;
            try {
                png = getAssets().open("bench/compare.png");
                drawn.setImageBitmap(BitmapFactory.decodeStream(png));
            } catch (IOException e) {
                Log.w(TAG, "cannot load the comparison picture", e);
            } finally {
                closeQuietly(png);
            }
            halves.addView(drawn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            root.addView(halves, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        status_ = new TextView(this);
        status_.setTypeface(Typeface.MONOSPACE);
        status_.setTextSize(12f);
        status_.setTextColor(Color.WHITE);
        status_.setBackgroundColor(0xAA000000);
        status_.setPadding(12, 8, 12, 8);
        root.addView(status_, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, (compare ? Gravity.BOTTOM : Gravity.TOP) | Gravity.LEFT));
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
        if (SOURCE_COMPARE.equals(source_)) {
            runCompare(surface, width, height);
            return;
        }
        final boolean clips = SOURCE_CLIPS.equals(source_);
        final int missing = clips ? R.string.bench_clips_missing : R.string.bench_no_recording;
        File[] indexes = clips ? copyClips("box5", "box30", "phone30") : new File[] {latestRecording()};
        if (indexes == null || indexes[0] == null) {
            show(getString(missing));
            return;
        }
        StringBuilder results = new StringBuilder();
        for (File index : indexes) {
            if (stop_) {
                return;
            }
            if (!runConfigs(index, surface, width, height, results)) {
                show(getString(missing));
                return;
            }
        }
        if (stop_) {
            return;
        }
        File folder = clips ? resultsFolder() : indexes[0].getParentFile();
        if (folder == null) {
            show(results.toString());
            return;
        }
        File saved = new File(folder, (clips ? "bench-clips-" : "bench-")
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

    /** The seven configurations on one recording or clip; false when there is nothing to play. */
    private boolean runConfigs(File index, Surface surface, int width, int height, StringBuilder results) {
        File video = new File(index.getParentFile(), index.getName().replace(".idx", ".h264"));
        List<Entry> entries;
        try {
            entries = readIndex(index);
        } catch (IOException e) {
            Log.e(TAG, "cannot read " + index, e);
            return false;
        }
        if (entries.isEmpty() || !video.isFile()) {
            return false;
        }
        final int fps = Settings.instance().video.fps() == 2 ? 60 : 30;
        final double lastMs = entries.get(entries.size() - 1).arrivalMs;
        if (results.length() > 0) {
            results.append('\n');
        }
        results.append(String.format(Locale.US, "%s, %d msg, %.1f s, %dx%d\n", video.getName(), entries.size(),
                lastMs / 1000.0, width, height));
        for (int i = 0; i < LABELS.length && !stop_; ++i) {
            show(results + String.format(Locale.US, "\n[%d/%d] %s ...", i + 1, LABELS.length, LABELS[i]));
            String line = runOne(OPTIONS[i], fps, surface, width, height, video, entries);
            results.append(String.format(Locale.US, "%-18s %s\n", LABELS[i], line));
            show(results.toString());
            SystemClock.sleep(PAUSE_MS);
        }
        return true;
    }

    /** The box clip over and over with the decoder the settings ask for, until the page closes. */
    private void runCompare(Surface surface, int width, int height) {
        File[] clip = copyClips("box30");
        List<Entry> entries = null;
        try {
            entries = clip == null ? null : readIndex(clip[0]);
        } catch (IOException e) {
            Log.e(TAG, "cannot read the clip", e);
        }
        if (entries == null || entries.isEmpty()) {
            show(getString(R.string.bench_clips_missing));
            return;
        }
        File video = new File(clip[0].getParentFile(), clip[0].getName().replace(".idx", ".h264"));
        OMXVideoCodec codec = new OMXVideoCodec(30, OMXVideoOutput.decoderOptions(Settings.instance()));
        codec.setSurface(surface, width, height);
        if (!codec.init()) {
            codec.shutdown();
            show("init failed");
            return;
        }
        show(getString(R.string.bench_compare_hint));
        // Every round starts again from the clip's keyframe, with later timestamps.
        final long roundUs = entries.get(entries.size() - 1).timestampUs + 1000000L;
        for (long round = 0; !stop_; ++round) {
            if (!replay(codec, video, entries, Long.MAX_VALUE, round * roundUs)) {
                break;
            }
        }
        codec.shutdown();
    }

    /** Copies the named clips from the APK to the cache; their .idx files, or null. */
    private File[] copyClips(String... names) {
        File folder = new File(getCacheDir(), "bench");
        if (!folder.isDirectory() && !folder.mkdirs()) {
            return null;
        }
        File[] indexes = new File[names.length];
        byte[] buffer = new byte[64 * 1024];
        for (int i = 0; i < names.length; ++i) {
            for (String extension : new String[] {".h264", ".idx"}) {
                InputStream in = null;
                OutputStream out = null;
                try {
                    in = getAssets().open("bench/" + names[i] + extension);
                    out = new FileOutputStream(new File(folder, names[i] + extension));
                    int count;
                    while ((count = in.read(buffer)) > 0) {
                        out.write(buffer, 0, count);
                    }
                } catch (IOException e) {
                    Log.w(TAG, "cannot copy the clip " + names[i] + extension, e);
                    return null;
                } finally {
                    closeQuietly(in);
                    closeQuietly(out);
                }
            }
            indexes[i] = new File(folder, names[i] + ".idx");
        }
        return indexes;
    }

    /** Where the clip results go: the rec folder of the log (USB stick), or the app's own. */
    private File resultsFolder() {
        File base = ODALog.resolveWritableLogBaseDir(new File(Settings.instance().advanced.logDir().trim()));
        File folder = base != null ? new File(base, "rec") : null;
        if (folder != null && (folder.isDirectory() || folder.mkdirs())) {
            return folder;
        }
        File own = getExternalFilesDir(null);
        folder = own != null ? new File(own, "rec") : null;
        return folder != null && (folder.isDirectory() || folder.mkdirs()) ? folder : null;
    }

    /** Feeds the messages with their original timing; false when stopped or the file breaks off. */
    private boolean replay(OMXVideoCodec codec, File video, List<Entry> entries, long limitMs, long timestampOffsetUs) {
        InputStream in = null;
        try {
            in = new BufferedInputStream(new FileInputStream(video), 1 << 16);
            byte[] bytes = new byte[256 * 1024];
            ByteBuffer buffer = ByteBuffer.allocateDirect(bytes.length);
            final long start = SystemClock.uptimeMillis();
            for (Entry entry : entries) {
                if (stop_ || entry.arrivalMs > limitMs) {
                    break;
                }
                if (entry.bytes > bytes.length) {
                    bytes = new byte[entry.bytes];
                    buffer = ByteBuffer.allocateDirect(entry.bytes);
                }
                if (!readFully(in, bytes, entry.bytes)) {
                    return false;
                }
                final long wait = start + (long) entry.arrivalMs - SystemClock.uptimeMillis();
                if (wait > 0) {
                    SystemClock.sleep(wait);
                }
                buffer.clear();
                buffer.put(bytes, 0, entry.bytes);
                buffer.flip();
                // The codec configuration keeps its zero timestamp.
                codec.mediaDecode(entry.timestampUs == 0 ? 0 : entry.timestampUs + timestampOffsetUs, buffer,
                        entry.bytes);
            }
            return !stop_;
        } catch (IOException e) {
            Log.w(TAG, "replay failed", e);
            return false;
        } finally {
            closeQuietly(in);
        }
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
        if (replay(codec, video, entries, REPLAY_LIMIT_MS, 0)) {
            SystemClock.sleep(DRAIN_MS);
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
