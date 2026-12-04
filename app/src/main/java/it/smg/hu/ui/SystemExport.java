package it.smg.hu.ui;

import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

import it.smg.hu.config.ODALog;
import it.smg.hu.config.Settings;
import it.smg.libs.common.Log;

/**
 * Copies the head unit's system files that any app can read to a folder on
 * the USB stick, to study offline how the Honda software works (its echo
 * canceller, the phone, the audio routes) instead of guessing: apps,
 * framework, libraries, programs and configuration under /system, plus a
 * listing with permissions and links, the installed packages, the system
 * properties, the environment, the audio devices, the running processes and
 * the system services. Read only: nothing on the head unit changes.
 *
 * The official update packages (RC6, RC8) cannot stand in for this: their
 * Android part is signed and encrypted, and it may not be this unit's version.
 */
public final class SystemExport {

    private static final String TAG = "SystemExport";

    /** Called on the export's thread. */
    public interface Listener {
        void onProgress(int files, long bytes);

        /**
         * folder is null when nothing could be written; error is null on
         * success and {@link #STOPPED} when the user stopped the export.
         */
        void onDone(File folder, int files, long bytes, int skipped, String error);
    }

    /** The error reported when the user stopped the export. */
    public static final String STOPPED = "stopped";

    private static final String[] ROOTS = {
            "/system/build.prop", "/system/etc", "/system/framework", "/system/app",
            "/system/lib", "/system/bin", "/system/xbin", "/system/vendor", "/system/usr"};
    private static final long MAX_FILE_BYTES = 300L * 1024 * 1024;
    private static final long SPARE_BYTES = 50L * 1024 * 1024;
    private static final long COMMAND_TIMEOUT_MS = 20000;
    private static final String[][] COMMANDS = {
            {"listing.txt", "ls", "-lR", "/system"},
            {"getprop.txt", "getprop"},
            {"packages.txt", "pm", "list", "packages", "-f"},
            {"services.txt", "service", "list"},
            {"processes.txt", "ps"},
            {"mounts.txt", "cat", "/proc/mounts"},
            {"df.txt", "df"},
            {"cpuinfo.txt", "cat", "/proc/cpuinfo"},
            {"kernel.txt", "cat", "/proc/version"},
            {"asound-cards.txt", "cat", "/proc/asound/cards"},
            {"asound-pcm.txt", "cat", "/proc/asound/pcm"},
            {"asound-devices.txt", "cat", "/proc/asound/devices"},
            {"audio-flinger.txt", "dumpsys", "media.audio_flinger"},
            {"audio-policy.txt", "dumpsys", "media.audio_policy"},
    };

    private final Listener listener_;
    private final AtomicBoolean stop_;
    private final List<String> skipped_ = new ArrayList<>();
    private final List<String> links_ = new ArrayList<>();
    private int files_;
    private long bytes_;

    SystemExport(Listener listener, AtomicBoolean stop) {
        listener_ = listener;
        stop_ = stop;
    }

    /**
     * The folder next to the logs when it is on a USB stick; null when the
     * stick is not there. A log folder on the head unit's own storage (the
     * stick's mount point left empty) does not count: the export is too big
     * for it.
     */
    public static File stickFolder() {
        final File base = ODALog.resolveWritableLogBaseDir(new File(Settings.instance().advanced.logDir().trim()));
        if (base == null) {
            return null;
        }
        final List<String> mounts = mountPoints();
        if (mounts.isEmpty()) {
            return base; // cannot tell; the space check still guards
        }
        final String where = mountPointOf(canonicalPath(base), mounts);
        final File internal = Environment.getExternalStorageDirectory();
        final String internalWhere = internal != null ? mountPointOf(canonicalPath(internal), mounts) : null;
        if (where == null || "/".equals(where) || where.equals(internalWhere)) {
            return null;
        }
        return base;
    }

    /** Runs the whole export on the calling thread (not the main one); stop ends it early. */
    public static void run(Listener listener, AtomicBoolean stop) {
        new SystemExport(listener, stop).export();
    }

    private void export() {
        final File base = stickFolder();
        if (base == null) {
            listener_.onDone(null, 0, 0, 0, "no USB stick");
            return;
        }
        final long needed = sizeOf(ROOTS) + SPARE_BYTES;
        final long free = freeBytes(base);
        if (free >= 0 && free < needed) {
            listener_.onDone(null, 0, 0, 0, "not enough space on the stick: " + (needed >> 20)
                    + " MB needed, " + (free >> 20) + " MB free");
            return;
        }
        final File folder = new File(base, "system-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()));
        if (!folder.mkdirs()) {
            listener_.onDone(null, 0, 0, 0, "cannot create " + folder);
            return;
        }
        String error = null;
        try {
            writeText(new File(folder, "info.txt"), info());
            writeText(new File(folder, "env.txt"), environment());
            for (String[] command : COMMANDS) {
                checkStop();
                final String[] argv = new String[command.length - 1];
                System.arraycopy(command, 1, argv, 0, argv.length);
                writeText(new File(folder, command[0]), runCommand(argv));
            }
            final File target = new File(folder, "system-files");
            for (String root : ROOTS) {
                copyTree(new File(root), new File(target, root.substring(1)));
            }
        } catch (IOException e) {
            Log.w(TAG, "export ended early", e);
            error = stop_.get() ? STOPPED : describe(e);
        }
        // Written even when it ended early: they say what is on the stick and what is not.
        try {
            writeText(new File(folder, "links.txt"), join(links_));
            writeText(new File(folder, "skipped.txt"), join(skipped_));
        } catch (IOException e) {
            if (error == null) {
                error = describe(e);
            }
        }
        listener_.onDone(folder, files_, bytes_, skipped_.size(), error);
    }

    /**
     * Copies source to target, a folder with everything below it. Links are
     * listed in links.txt instead of followed; files that cannot be read or
     * written are listed in skipped.txt and the rest goes on.
     */
    void copyTree(File source, File target) throws IOException {
        checkStop();
        if (!source.exists()) {
            return;
        }
        try {
            if (isLink(source)) {
                links_.add(source.getPath() + " -> " + source.getCanonicalPath());
                return;
            }
        } catch (IOException e) {
            skipped_.add(source.getPath() + " (" + describe(e) + ")");
            return;
        }
        if (source.isDirectory()) {
            final File[] children = source.listFiles();
            if (children == null) {
                skipped_.add(source.getPath() + " (unreadable folder)");
                return;
            }
            for (File child : children) {
                copyTree(child, new File(target, child.getName()));
            }
            return;
        }
        if (!source.canRead()) {
            skipped_.add(source.getPath() + " (unreadable)");
            return;
        }
        if (source.length() > MAX_FILE_BYTES) {
            skipped_.add(source.getPath() + " (" + (source.length() >> 20) + " MB, too big)");
            return;
        }
        final File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(source);
            out = new FileOutputStream(target);
            final byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                checkStop();
                out.write(buffer, 0, read);
                bytes_ += read;
            }
            out.flush();
            files_++;
            if (files_ % 25 == 0) {
                listener_.onProgress(files_, bytes_);
            }
        } catch (IOException e) {
            closeQuietly(out);
            out = null;
            target.delete();
            if (stop_.get()) {
                throw e;
            }
            // A name FAT32 refuses, a file that vanished: noted, the rest goes on.
            skipped_.add(source.getPath() + " (" + describe(e) + ")");
            if (parent != null && freeBytes(parent) == 0) {
                throw new IOException("USB stick full");
            }
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
    }

    int files() {
        return files_;
    }

    long bytes() {
        return bytes_;
    }

    List<String> links() {
        return Collections.unmodifiableList(links_);
    }

    List<String> skipped() {
        return Collections.unmodifiableList(skipped_);
    }

    /** The mount point holding path: the longest one that is path or one of its parents; null when none. */
    static String mountPointOf(String path, List<String> mountPoints) {
        String best = null;
        for (String point : mountPoints) {
            final boolean holds = path.equals(point)
                    || path.startsWith(point.endsWith("/") ? point : point + "/");
            if (holds && (best == null || point.length() > best.length())) {
                best = point;
            }
        }
        return best;
    }

    private void checkStop() throws IOException {
        if (stop_.get()) {
            throw new IOException(STOPPED);
        }
    }

    /** The mount points in /proc/mounts; empty when it cannot be read. */
    private static List<String> mountPoints() {
        final List<String> points = new ArrayList<>();
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader("/proc/mounts"));
            String line;
            while ((line = reader.readLine()) != null) {
                final String[] fields = line.split(" ");
                if (fields.length > 1) {
                    points.add(fields[1].replace("\\040", " "));
                }
            }
        } catch (IOException e) {
            points.clear();
        } finally {
            closeQuietly(reader);
        }
        return points;
    }

    private static long sizeOf(String[] roots) {
        long total = 0;
        for (String root : roots) {
            total += sizeOf(new File(root));
        }
        return total;
    }

    private static long sizeOf(File file) {
        try {
            if (!file.exists() || isLink(file)) {
                return 0;
            }
        } catch (IOException e) {
            return 0;
        }
        if (!file.isDirectory()) {
            return file.length() <= MAX_FILE_BYTES ? file.length() : 0;
        }
        long total = 0;
        final File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                total += sizeOf(child);
            }
        }
        return total;
    }

    // A link points somewhere else: its canonical path differs from the one it is listed under.
    private static boolean isLink(File file) throws IOException {
        final File parent = file.getParentFile();
        if (parent == null) {
            return false;
        }
        final File listed = new File(parent.getCanonicalFile(), file.getName());
        return !listed.getCanonicalPath().equals(listed.getAbsolutePath());
    }

    private static String canonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    private static long freeBytes(File folder) {
        try {
            final StatFs stat = new StatFs(folder.getPath());
            return (long) stat.getAvailableBlocks() * stat.getBlockSize();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static String info() {
        return "date " + new Date()
                + "\nBuild.DISPLAY " + Build.DISPLAY
                + "\nBuild.ID " + Build.ID
                + "\nBuild.FINGERPRINT " + Build.FINGERPRINT
                + "\nBuild.MANUFACTURER " + Build.MANUFACTURER
                + "\nBuild.MODEL " + Build.MODEL
                + "\nBuild.BOARD " + Build.BOARD
                + "\nBuild.HARDWARE " + Build.HARDWARE
                + "\nBuild.VERSION.RELEASE " + Build.VERSION.RELEASE
                + "\nBuild.VERSION.INCREMENTAL " + Build.VERSION.INCREMENTAL + "\n";
    }

    // BOOTCLASSPATH among them: needed to turn the odex files back into code.
    private static String environment() {
        final StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> entry : new TreeMap<>(System.getenv()).entrySet()) {
            text.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        }
        return text.toString();
    }

    // The command's output and errors; a command that is missing, refused or
    // stuck leaves its error in the file instead. The output is read on its own
    // thread and given up after COMMAND_TIMEOUT_MS, the command killed, so the
    // export always ends: a killed command's own children can keep the pipe open.
    private static String runCommand(String[] argv) {
        final StringBuffer text = new StringBuffer();
        Process process = null;
        try {
            process = new ProcessBuilder(argv).redirectErrorStream(true).start();
            process.getOutputStream().close();
            final InputStream output = process.getInputStream();
            final Thread reader = new Thread(() -> {
                try {
                    final BufferedReader lines = new BufferedReader(new InputStreamReader(output, "UTF-8"));
                    String line;
                    while ((line = lines.readLine()) != null) {
                        text.append(line).append('\n');
                    }
                    lines.close();
                } catch (IOException e) {
                    text.append('[').append(e).append("]\n");
                }
            }, "ODA-export-command");
            reader.setDaemon(true);
            reader.start();
            reader.join(COMMAND_TIMEOUT_MS);
            if (reader.isAlive()) {
                text.append("[stopped after ").append(COMMAND_TIMEOUT_MS / 1000).append(" s]\n");
            } else {
                text.append(exitOf(process));
            }
        } catch (IOException | InterruptedException e) {
            text.append('[').append(e).append("]\n");
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
        return text.toString();
    }

    // The exit code, waiting a little: the output can end just before the command does.
    private static String exitOf(Process process) throws InterruptedException {
        for (int i = 0; i < 40; i++) {
            try {
                return "[exit " + process.exitValue() + "]\n";
            } catch (IllegalThreadStateException running) {
                Thread.sleep(50);
            }
        }
        return "[still running after its output ended: stopped]\n";
    }

    private static String describe(IOException e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static String join(List<String> lines) {
        final StringBuilder text = new StringBuilder();
        for (String line : lines) {
            text.append(line).append('\n');
        }
        return text.toString();
    }

    private static void writeText(File file, String text) throws IOException {
        Writer out = null;
        try {
            out = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
            out.write(text);
            out.flush();
        } finally {
            closeQuietly(out);
        }
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
            }
        }
    }
}
