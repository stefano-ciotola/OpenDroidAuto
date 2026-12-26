package it.smg.hu.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** Road trial only. Accessed by the journal writer, including after process restart. */
final class DriveStorage {
    private static final Pattern MOUNT = Pattern.compile("/mnt/sdcard/usbdrive[0-9]+");
    private final File cache;
    private boolean checkCache = true;

    DriveStorage(File cache) { this.cache = cache; }

    boolean backlog() { return checkCache; }

    // Honda can assign a different drive number after sleep. Only use an
    // existing ODA-fork folder on a verified mount. Fail closed on ambiguity.
    static File locate(List<String> mounts) {
        File result = null;
        for (String root : mounts) {
            if (!MOUNT.matcher(root).matches()) continue;
            try {
                File base = new File(root, "ODA-fork");
                File logs = new File(base, "logs");
                if (!base.isDirectory() || !logs.equals(logs.getCanonicalFile())
                        || !ODALog.verifiedUsb(logs.getPath(), mounts)) continue;
                if (result != null && !result.equals(logs)) return null;
                result = logs;
            } catch (IOException | SecurityException unavailable) {
                // A disconnected mount cannot receive this batch.
            }
        }
        return result;
    }

    File write(DriveJournal journal, File logs, long now) throws IOException {
        if (logs != null) {
            try {
                if (!logs.isDirectory() && !logs.mkdir() && !logs.isDirectory()) {
                    throw new IOException("USB log folder unavailable");
                }
                File recovered = checkCache ? export(logs) : null;
                checkCache = false;
                return journal.pending() ? journal.flush(logs, now) : recovered;
            } catch (IOException | SecurityException unavailable) {
                // A mount can be visible but read-only or removed during a write.
            }
        }
        checkCache = true;
        if (journal.pending()) journal.cache(cache, now);
        return null;
    }

    private File export(File logs) throws IOException {
        if (!cache.exists()) return null;
        String[] parts = cache.list((dir, name) -> name.matches("drive-[0-9]{13}\\.txt"));
        if (parts == null) throw new IOException("Cache unavailable");
        Arrays.sort(parts);
        File latest = null;
        for (String part : parts) {
            File source = new File(cache, part);
            if (!source.isFile() || !source.equals(source.getCanonicalFile())) continue;
            long wall = Long.parseLong(part.substring(6, 19));
            File dest;
            do {
                dest = new File(logs, "drive-" + wall++ + ".txt");
            } while (dest.exists());
            // Publish only a complete file. Keep the original on any transfer error.
            File tmp = File.createTempFile("jazzplay-", ".part", logs);
            try {
                try (FileInputStream in = new FileInputStream(source);
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] bytes = new byte[16384];
                    int n;
                    while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
                    out.getFD().sync();
                }
                if (tmp.length() != source.length() || !tmp.renameTo(dest)) {
                    throw new IOException("Incomplete log transfer");
                }
            } finally {
                if (tmp.exists()) tmp.delete();
            }
            if (!source.delete()) throw new IOException("Cache cleanup failed");
            DriveJournal.prune(logs, dest, DriveJournal.KEEP);
            latest = dest;
        }
        return latest;
    }
}
