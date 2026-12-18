package it.smg.hu.projection;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import it.smg.hu.R;
import it.smg.hu.ui.UserNotice;
import it.smg.libs.common.Log;

/**
 * What is done once when the head unit's sound server is found not to
 * answer (AudioGate): the driver is told, and the log gets what each thread
 * of the sound server and of the Honda's interruption service is waiting
 * on, as the kernel tells it in /proc, and the calls between processes that
 * are still waiting for their answer, each with who called whom, as the
 * kernel lists them where this head unit lets them be read. On 18 December
 * 2026 the server was found like that after a restart and nothing in the
 * log said what it was stuck in, or who it was waiting for; with this the
 * next time would.
 *
 * Reading only, on a thread of its own, once per spell; what cannot be read
 * is said and left.
 */
public final class StuckReport {

    private static final String TAG = "StuckReport";
    /** The processes worth looking at, by the end of their command line. */
    private static final String[] PROCESSES = {"/system/bin/mediaserver", "/system/bin/IntrSndSvc", "system_server"};
    private static final int MAX_THREADS = 80;
    /** The kernel's list of the calls between processes that have not been answered yet. */
    private static final String[] WAITING_CALLS = {"/sys/kernel/debug/binder/transactions", "/proc/binder/transactions"};
    private static final int MAX_CALLS_BYTES = 64 * 1024;
    private static final int MAX_CALLS_LINES = 150;

    private StuckReport() {
    }

    /** Tells the driver once per spell of AudioGate.stuck(); the caller has found it stuck. */
    public static void tell() {
        final AudioGate gate = AudioGate.app();
        if (!gate.tellOnce()) {
            return;
        }
        Log.e(TAG, "the head unit's sound server does not answer (" + gate.describe() + "): no sound until it is restarted");
        UserNotice.show(R.string.audio_stuck_toast);
        final Thread dump = new Thread(StuckReport::dump, "ODA-stuck-report");
        dump.setDaemon(true);
        dump.start();
    }

    private static void dump() {
        try {
            final File[] entries = new File("/proc").listFiles();
            if (entries == null) {
                return;
            }
            for (File entry : entries) {
                final String name = entry.getName();
                if (name.isEmpty() || !Character.isDigit(name.charAt(0))) {
                    continue;
                }
                final String command = firstWord(read(new File(entry, "cmdline"), 256));
                for (String wanted : PROCESSES) {
                    if (command.endsWith(wanted)) {
                        dumpThreads(name, command);
                    }
                }
            }
        } catch (Throwable e) {
            Log.e(TAG, "report failed", e);
        }
        try {
            dumpWaitingCalls();
        } catch (Throwable e) {
            Log.e(TAG, "report of the waiting calls failed", e);
        }
    }

    private static void dumpWaitingCalls() {
        for (String path : WAITING_CALLS) {
            final String text = readAll(new File(path), MAX_CALLS_BYTES);
            if (text.isEmpty()) {
                continue;
            }
            final List<String> lines = waitingCalls(text, MAX_CALLS_LINES);
            Log.w(TAG, "calls between processes still waiting (" + path + "): " + lines.size() + " lines");
            for (String line : lines) {
                Log.w(TAG, "  " + line);
            }
            return;
        }
        Log.w(TAG, "the kernel's list of waiting calls is not readable here");
    }

    /**
     * Of the kernel's list, the lines that say something: each process and
     * thread that has a call out or in, and the calls themselves ("outgoing
     * transaction 5120: ... from 2053:2060 to 114:300 code 5 ..."). At most
     * max lines; the last one says so when there were more.
     */
    static List<String> waitingCalls(String text, int max) {
        final List<String> kept = new ArrayList<>();
        if (text == null) {
            return kept;
        }
        String process = null;
        String thread = null;
        for (String raw : text.split("\n")) {
            final String line = raw.trim();
            if (line.startsWith("proc ")) {
                process = line;
                thread = null;
            } else if (line.startsWith("thread ")) {
                thread = line;
            } else if (line.contains("transaction ") && !line.startsWith("binder transactions")) {
                if (kept.size() >= max) {
                    kept.add("... more than " + max + " lines");
                    break;
                }
                // The process and the thread are said once, before their first call.
                if (process != null) {
                    kept.add(process);
                    process = null;
                }
                if (thread != null) {
                    kept.add(thread);
                    thread = null;
                }
                kept.add(line);
            }
        }
        return kept;
    }

    private static void dumpThreads(String pid, String command) {
        final File[] tasks = new File("/proc/" + pid + "/task").listFiles();
        if (tasks == null) {
            Log.w(TAG, command + " (" + pid + "): threads not readable");
            return;
        }
        final StringBuilder line = new StringBuilder();
        int threads = 0;
        for (File task : tasks) {
            if (threads++ >= MAX_THREADS) {
                break;
            }
            final String stat = read(new File(task, "stat"), 512);
            final String waits = read(new File(task, "wchan"), 128).trim();
            line.append(task.getName()).append(' ').append(threadName(stat)).append(' ').append(threadState(stat));
            if (!waits.isEmpty() && !waits.equals("0")) {
                line.append(' ').append(waits);
            }
            line.append(" | ");
            if (line.length() > 700) {
                Log.w(TAG, command + " (" + pid + "): " + line);
                line.setLength(0);
            }
        }
        if (line.length() > 0) {
            Log.w(TAG, command + " (" + pid + "): " + line);
        }
    }

    /** The name between the brackets of a stat line: "114 (mediaserver) S ...". */
    static String threadName(String stat) {
        final int open = stat.indexOf('(');
        final int close = stat.lastIndexOf(')');
        return open >= 0 && close > open ? stat.substring(open + 1, close) : "?";
    }

    /** The state letter after the name: R running, S sleeping, D waiting on the disk or a driver. */
    static String threadState(String stat) {
        final int close = stat.lastIndexOf(')');
        return close >= 0 && close + 2 < stat.length() ? stat.substring(close + 2, close + 3) : "?";
    }

    /** A command line up to its first NUL. */
    static String firstWord(String commandLine) {
        final int end = commandLine.indexOf('\0');
        return (end >= 0 ? commandLine.substring(0, end) : commandLine).trim();
    }

    /** A whole file, up to max bytes, read as the kernel hands it out: a piece at a time. */
    private static String readAll(File file, int max) {
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            final ByteArrayOutputStream all = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            int n;
            while (all.size() < max && (n = in.read(buffer)) > 0) {
                all.write(buffer, 0, Math.min(n, max - all.size()));
            }
            return new String(all.toByteArray(), "US-ASCII");
        } catch (IOException | SecurityException e) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // Read already.
                }
            }
        }
    }

    private static String read(File file, int max) {
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            final byte[] buffer = new byte[max];
            final int n = in.read(buffer);
            return n > 0 ? new String(buffer, 0, n, "US-ASCII") : "";
        } catch (IOException | SecurityException e) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // Read already.
                }
            }
        }
    }
}
