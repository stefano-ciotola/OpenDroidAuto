package it.smg.hu.config;

import android.os.Environment;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import it.smg.libs.common.ILog;

public class ODALog implements ILog {

    private static final String PACKAGE_NAME = "it.smg.hu";
    private static final String TAG = "ODALog";
    /**
     * The log goes only to a USB stick, never to the head unit's own storage
     * (where the stick's mount point is an empty folder when the stick is
     * out); each drive is one file, cut at 4 MB with 4 older parts kept (at
     * most 20 MB a drive), and the last KEEP_LOGS drives are kept.
     */
    private static final int KEEP_LOGS = 12;
    private static final String ROTATION = " -r 4096 -n 4";
    private static final Pattern LOG_FILE = Pattern.compile("logcat_(\\d+)\\.txt(\\.\\d+)?");
    /** The stick can mount after the app starts (at the car's start): looked for again every ten seconds. */
    private static final long STICK_RETRY_MS = 10000;
    /**
     * For an hour. It was three minutes: on 18 December 2026, after a
     * forced restart of the head unit, no log was started in that time,
     * the session that mattered ran without one and nothing could tell
     * afterwards what had happened in it.
     */
    private static final int STICK_RETRIES = 360;
    private Thread stickWaiter_;

    private final Settings settings_;
    private Process logProcess_;
    private int logLevel_;
    private boolean logProtocol_;

    public ODALog(){
        settings_ = Settings.instance();
        setLogLevel_(settings_.advanced.logLevel());
        setLogProtocol_(settings_.advanced.logProtocol());

        initProcessLog();
    }

    @Override
    public int logLevel_() {
        return logLevel_;
    }

    @Override
    public void setLogLevel_(int logLevel){
        logLevel_ = logLevel;
    }

    @Override
    public void setLogProtocol_(boolean logProtocol){
        logProtocol_ = logProtocol;
    }

    @Override
    public boolean logProtocol_(){
        return logProtocol_;
    }

    @Override
    public void reload() {
        initProcessLog();
    }

    @Override
    public void shutdown() {
        _deInit();
    }

    private void initProcessLog(){
        if (logProcess_ != null){
            _deInit();
        }

        if (!it.smg.hu.BuildConfig.ROAD_AUDIO && settings_.advanced.enabledDebug()) {
            v_(TAG, "log enabled");
            if (isExternalStorageWritable()) {
                v_(TAG, "external storage writable");
                String extStoragePath = settings_.advanced.logDir();

                if (extStoragePath != null && !extStoragePath.trim().isEmpty()) {
                    final File wanted = new File(extStoragePath.trim());
                    File extStorageDir = onRemovableVolume(wanted) ? resolveWritableLogBaseDir(wanted) : null;
                    if (extStorageDir == null) {
                        waitForStick();
                    }
                    if (extStorageDir != null) {
                        File logDirectory = new File(extStorageDir, "logs");
                        File logFile = new File(logDirectory, "logcat_" + System.currentTimeMillis() + ".txt");

                        // create log folder
                        if (!logDirectory.exists()) {
                            if (!logDirectory.mkdir()){
                                w_(TAG, "log directory " + logDirectory + " doesn't created");
                                return;
                            }
                        }

                        // A logcat spawned here is a separate process: it survives our
                        // own process being killed or crashing, keeping the output file
                        // open and draining the ring buffer forever. Without this the
                        // leftovers pile up across restarts (one per app launch), and
                        // several logcat writing the full stream to the same (often
                        // USB) volume starves the A/V pipeline badly enough to stall
                        // video and stutter audio. Reap the previous one first.
                        File pidFile = new File(logDirectory, "logcat.pid");
                        killLeakedLogProcess(pidFile);
                        pruneOldLogs(logDirectory);

                        // What the system's log still holds is NOT cleared
                        // first, as it used to be: it is the last minute before
                        // this start, and when this start follows a process
                        // that died, or a stick that came late, that minute
                        // is the one that tells why (18 December 2026: it was
                        // thrown away, with the end of the session that had
                        // left the head unit without sound). Two files of one
                        // drive may now begin with the same lines.
                        try {
                            v_(TAG, "start logcat process");
                            // Do NOT add "*:S" here to trim the volume: a logcat
                            // filterspec matches exact tags, and this app logs under
                            // "ODA/<subtag>" tags, never under its package name. So
                            // PACKAGE_NAME matches nothing, silencing everything else
                            // would empty the file, and it would also drop the
                            // DEBUG/ActivityManager/AudioFlinger lines that make
                            // native crashes and ANRs diagnosable in the first place.
                            String cmd = "logcat -v threadtime -f " + logFile + ROTATION + " " + PACKAGE_NAME + ":V";
                            // Record the child's pid so the next launch can reap it:
                            // "exec" makes logcat inherit the shell's pid, so the value
                            // written by "$$" stays valid for the logcat itself.
                            try {
                                logProcess_ = Runtime.getRuntime().exec(new String[]{"sh", "-c",
                                        "echo $$ > '" + pidFile.getAbsolutePath() + "'; exec " + cmd});
                            } catch (IOException noShell) {
                                // No usable shell: still log, just without the pid
                                // bookkeeping that lets the next launch reap us.
                                w_(TAG, "shell unavailable, starting logcat directly: " + noShell);
                                logProcess_ = Runtime.getRuntime().exec(cmd);
                            }
                            Thread.sleep(200);
                            v_(TAG, "started log process with cmd: " + cmd);
                        } catch (IOException e) {
                            e_(TAG, "error in start log process", e);
                            _deInit();
                        } catch (InterruptedException ignored) {
                            _deInit();
                        }
                    } else {
                        w_(TAG, "log base directory unavailable: " + extStoragePath);
                    }
                }
            } else if (isExternalStorageReadable()) {
                w_(TAG, "log storage readonly");
            } else {
                w_(TAG, "log storage not accessible");
            }
        }
    }

    /**
     * Looks for the stick again every STICK_RETRY_MS, STICK_RETRIES times,
     * and starts the log when it is there (and the log is still wanted).
     */
    private synchronized void waitForStick() {
        if (stickWaiter_ != null && stickWaiter_.isAlive()) {
            return;
        }
        stickWaiter_ = new Thread(() -> {
            for (int i = 0; i < STICK_RETRIES; i++) {
                try {
                    Thread.sleep(STICK_RETRY_MS);
                } catch (InterruptedException e) {
                    return;
                }
                if (logProcess_ != null || !settings_.advanced.enabledDebug()) {
                    return;
                }
                final String path = settings_.advanced.logDir();
                if (path != null && !path.trim().isEmpty() && onRemovableVolume(new File(path.trim()))) {
                    initProcessLog();
                    return;
                }
            }
        }, "ODA-log-stick");
        stickWaiter_.setDaemon(true);
        stickWaiter_.start();
    }

    /** Deletes the oldest drives' logs, keeping the last KEEP_LOGS - 1 (the new one makes KEEP_LOGS). */
    static void pruneOldLogs(File logDirectory) {
        final String[] names = logDirectory.list();
        if (names == null) {
            return;
        }
        final List<Long> drives = new ArrayList<>();
        for (String name : names) {
            final Matcher matcher = LOG_FILE.matcher(name);
            if (matcher.matches()) {
                final Long drive = Long.valueOf(matcher.group(1));
                if (!drives.contains(drive)) {
                    drives.add(drive);
                }
            }
        }
        if (drives.size() < KEEP_LOGS) {
            return;
        }
        Collections.sort(drives, Collections.reverseOrder());
        final List<Long> old = drives.subList(KEEP_LOGS - 1, drives.size());
        for (String name : names) {
            final Matcher matcher = LOG_FILE.matcher(name);
            if (matcher.matches() && old.contains(Long.valueOf(matcher.group(1)))) {
                new File(logDirectory, name).delete();
            }
        }
    }

    /**
     * Whether path (or the nearest folder above it that exists) is on a
     * volume of its own, a USB stick, rather than on the head unit's own
     * storage: its mount point in /proc/mounts is neither "/" nor the one of
     * Environment.getExternalStorageDirectory(). True when that cannot be
     * read, as before.
     */
    public static boolean onRemovableVolume(File path) {
        final List<String> mounts = mountPoints();
        if (mounts.isEmpty()) {
            return true;
        }
        File existing = path;
        while (existing != null && !existing.exists()) {
            existing = existing.getParentFile();
        }
        if (existing == null) {
            return false;
        }
        final String where = mountPointOf(canonicalPath(existing), mounts);
        final File internal = Environment.getExternalStorageDirectory();
        final String internalWhere = internal != null ? mountPointOf(canonicalPath(internal), mounts) : null;
        return where != null && !"/".equals(where) && !where.equals(internalWhere);
    }

    /** The mount point holding path: the longest one that is path or one of its parents; null when none. */
    public static String mountPointOf(String path, List<String> mountPoints) {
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

    /** The mount points in /proc/mounts; empty when it cannot be read. */
    static List<String> mountPoints() {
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
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
        return points;
    }

    // These are the Honda mount points in /proc/mounts, separate from the
    // internal storage reported by Environment.getExternalStorageDirectory().
    // MountService on MY15ADA advertises both usbdrive and usbdrive2.
    private static final Pattern HONDA_USB = Pattern.compile("/mnt/sdcard/usbdrive[0-9]*");

    static boolean isHondaUsbMount(String path) {
        return path != null && HONDA_USB.matcher(path).matches();
    }

    static boolean verifiedUsb(File base) {
        return verifiedUsb(base.getAbsolutePath(), mountPoints());
    }

    static boolean verifiedUsb(String path, List<String> mounts) {
        String mount = mountPointOf(path, mounts);
        return isHondaUsbMount(mount) && path.startsWith(mount + "/");
    }

    private static String canonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    public static File resolveWritableLogBaseDir(File extStorageDir) {
        if (extStorageDir == null) {
            return null;
        }
        if (extStorageDir.isDirectory()) {
            return extStorageDir;
        }
        if (extStorageDir.exists()) {
            return null;
        }
        // Create only a missing leaf folder (e.g. ODA/ on a mounted USB drive) without fabricating an unmounted mountpoint.
        File parent = extStorageDir.getParentFile();
        if (parent != null && parent.isDirectory() && extStorageDir.mkdir()) {
            return extStorageDir;
        }
        return null;
    }

    /**
     * Kills a logcat left behind by a previous run of this app, if it is still
     * alive. Only pids we recorded ourselves are touched, and killProcess is
     * restricted by the system to our own uid, so this cannot affect anything
     * outside the app.
     */
    private void killLeakedLogProcess(File pidFile){
        if (!pidFile.exists()) {
            return;
        }

        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(pidFile));
            String line = reader.readLine();
            if (line != null && !line.trim().isEmpty()) {
                int pid = Integer.parseInt(line.trim());
                // The pid file outlives reboots on removable storage, so the
                // recorded pid may have been recycled by an unrelated process.
                // Only kill it if it really still is our logcat.
                if (pid > 0 && pid != android.os.Process.myPid() && isLogcatProcess(pid)) {
                    v_(TAG, "reaping leaked log process " + pid);
                    android.os.Process.killProcess(pid);
                }
            }
        } catch (NumberFormatException | IOException e) {
            w_(TAG, "could not reap leaked log process: " + e);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {}
            }
            if (!pidFile.delete()) {
                w_(TAG, "could not delete " + pidFile);
            }
        }
    }

    /** Whether the given pid is still a logcat process, per /proc. */
    private boolean isLogcatProcess(int pid){
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader("/proc/" + pid + "/cmdline"));
            String cmdline = reader.readLine();
            return cmdline != null && cmdline.contains("logcat");
        } catch (IOException e) {
            // No such process any more, or /proc not readable: nothing to reap.
            return false;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {}
            }
        }
    }

    /* Checks if external storage is available for read and write */
    private boolean isExternalStorageWritable() {
        String state = Environment.getExternalStorageState();
        return Environment.MEDIA_MOUNTED.equals(state);
    }

    /* Checks if external storage is available to at least read */
    private boolean isExternalStorageReadable() {
        String state = Environment.getExternalStorageState();
        return Environment.MEDIA_MOUNTED.equals(state) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(state);
    }

    private void _deInit(){
        if (logProcess_ != null){
            try {
                v_(TAG, "Destroy log process");
                // Brief pause so logcat can flush the lines emitted just before
                // shutdown. This runs on the caller's thread (including the main
                // thread, via Log.shutdown() from the crash handler), so it has to
                // stay short.
                Thread.sleep(200);
                logProcess_.destroy();
                v_(TAG, "Log process destroyed");
                logProcess_ = null;
            } catch (InterruptedException ignored) {}
        }
    }

    @Override
    public boolean isVerbose_(){
        return logLevel_ <= Log.VERBOSE;
    }

    @Override
    public boolean isDebug_(){
        return logLevel_ <= Log.DEBUG;
    }

    @Override
    public boolean isInfo_(){
        return logLevel_ <= Log.INFO;
    }

    @Override
    public boolean isWarn_(){
        return logLevel_ <= Log.WARN;
    }

    @Override
    public boolean isError_(){
        return logLevel_ <= Log.ERROR;
    }

    private void log(int level, String tag, String message){
        log(level, tag, message, null);
    }

    private void log(int level, String tag, String message, Throwable t){
        doLog(level, tag, message, t);
    }

    private void doLog(int level, String tag, String message, Throwable t){
        switch (level){
            case Log.VERBOSE:
                Log.v("ODA/" + tag, message, t);
                break;
            case Log.DEBUG:
                Log.d("ODA/" + tag, message, t);
                break;
            case Log.WARN:
                Log.w("ODA/" + tag, message, t);
                break;
            case Log.ERROR:
                Log.e("ODA/" + tag, message, t);
                break;
            case Log.INFO:
            default:
                Log.i("ODA/" + tag, message, t);
                break;
        }
    }

    @Override
    public void v_(String tag, byte[] message){
        if (isVerbose_()) {
            String msg = bytesToHex(message);
            log(Log.VERBOSE, tag, msg);
        }
    }

    @Override
    public void v_(String tag, ByteBuffer buffer){
        if (isVerbose_()) {
            byte[] b = new byte[buffer.limit()];
            buffer.asReadOnlyBuffer().get(b);
            String msg = bytesToHex(b);
            log(Log.VERBOSE, tag, msg);
        }
    }

    @Override
    public void v_(String tag, String message){
        if (isVerbose_()) {
            log(Log.VERBOSE, tag, message);
        }
    }

    @Override
    public void v_(String tag, String message, Throwable t){
        if (isVerbose_()) {
            log(Log.VERBOSE, tag, message, t);
        }
    }

    @Override
    public void d_(String tag, String message){
        if (isDebug_()) {
            log(Log.DEBUG, tag, message);
        }
    }

    @Override
    public void d_(String tag, String message, Throwable t){
        if (isDebug_()) {
            log(Log.DEBUG, tag, message, t);
        }
    }

    @Override
    public void i_(String tag, String message){
        if (isInfo_()) {
            log(Log.INFO, tag, message);
        }
    }

    @Override
    public void i_(String tag, String message, Throwable t){
        if (isInfo_()) {
            log(Log.INFO, tag, message, t);
        }
    }

    @Override
    public void w_(String tag, String message){
        if (isWarn_()) {
            log(Log.WARN, tag, message);
        }
    }

    @Override
    public void w_(String tag, String message, Throwable t){
        if (isWarn_()) {
            log(Log.WARN, tag, message, t);
        }
    }

    @Override
    public void e_(String tag, String message){
        if (isError_()) {
            log(Log.ERROR, tag, message);
        }
    }

    @Override
    public void e_(String tag, String message, Throwable t){
        if (isError_()) {
            log(Log.ERROR, tag, message, t);
        }
    }

    private static final char[] HEX_ARRAY = "0123456789ABCDEF".toCharArray();
    private String bytesToHex(byte[] bytes) {
        char[] hexChars = new char[(bytes.length * 2) + bytes.length];
        for (int j = 0; j < bytes.length; j++) {
            int v = bytes[j] & 0xFF;
            hexChars[j * 3] = HEX_ARRAY[v >>> 4];
            hexChars[j * 3 + 1] = HEX_ARRAY[v & 0x0F];
            hexChars[j * 3 + 2] = ' ';
        }
        return "[ " + new String(hexChars) + "]";
    }
}