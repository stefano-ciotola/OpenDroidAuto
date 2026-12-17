package it.smg.hu.ui;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import it.smg.hu.config.ODALog;
import it.smg.hu.config.Settings;
import it.smg.libs.common.Log;

/**
 * The overlay's "Save": every section of the statistics in a text file,
 * stats-<date>-<time>.txt in a "stats" folder next to the logs (on the USB
 * stick, when the log folder is there), else in the app's own folder. Easier
 * to read than a photo of the screen, and it keeps all the sections at once.
 */
final class StatsSnapshot {

    private static final String TAG = "StatsSnapshot";

    private StatsSnapshot() {
    }

    /** The file written, or null when no folder could take it. Off the main thread. */
    static File save(Context context, String text) {
        return save(context, text, "stats");
    }

    /** The same, in a file whose name begins with prefix ("prove" for the guided tests' results). */
    static File save(Context context, String text, String prefix) {
        final File folder = folder(context);
        if (folder == null) {
            return null;
        }
        final File file = new File(folder, prefix + "-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt");
        Writer out = null;
        try {
            out = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
            out.write(text);
            out.flush();
            return file;
        } catch (IOException e) {
            Log.w(TAG, "cannot save " + file, e);
            return null;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static File folder(Context context) {
        final File base = ODALog.resolveWritableLogBaseDir(new File(Settings.instance().advanced.logDir().trim()));
        File folder = base != null ? new File(base, "stats") : null;
        if (folder != null && (folder.isDirectory() || folder.mkdirs())) {
            return folder;
        }
        final File own = context.getExternalFilesDir(null);
        folder = own != null ? new File(own, "stats") : null;
        return folder != null && (folder.isDirectory() || folder.mkdirs()) ? folder : null;
    }
}
