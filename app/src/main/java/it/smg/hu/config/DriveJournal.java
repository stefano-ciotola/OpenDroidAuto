package it.smg.hu.config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;

/** Bounded RAM backlog, including events before the USB stick mounts.
 * Only the writer touches the filesystem. Never prune logcat or manual exports. */
final class DriveJournal {
    private static final int CAPACITY = 128 * 1024;
    private static final int PART_BYTES = 2 * 1024 * 1024;
    private static final int KEEP = 12;
    private final ArrayDeque<String> records = new ArrayDeque<>();
    private int chars;
    private int dropped;
    private File current;

    synchronized void add(String line) {
        if (line.length() > CAPACITY) {
            dropped++;
            return;
        }
        while (chars + line.length() > CAPACITY) {
            chars -= records.removeFirst().length();
            dropped++;
        }
        records.addLast(line);
        chars += line.length();
    }

    private synchronized String take() {
        StringBuilder text = new StringBuilder(chars + 40);
        if (dropped > 0) text.append("omitted records: ").append(dropped).append('\n');
        for (String line : records) text.append(line);
        clear();
        return text.toString();
    }

    synchronized boolean pending() { return chars > 0 || dropped > 0; }

    synchronized void clear() {
        records.clear();
        chars = dropped = 0;
    }

    private synchronized void restore(String text) {
        if (chars + text.length() <= CAPACITY) {
            records.addFirst(text);
            chars += text.length();
        } else {
            dropped++;
        }
    }

    /** Single writer. A close after every batch avoids stale descriptors across sleep. */
    File flush(File folder, long wall) throws IOException {
        if (!pending()) return current;
        if (!folder.isDirectory() && !folder.mkdir() && !folder.isDirectory()) {
            throw new IOException("USB log folder unavailable");
        }
        if (current == null || !folder.equals(current.getParentFile()) || !current.isFile()
                || current.length() >= PART_BYTES) {
            File next;
            do {
                next = new File(folder, "drive-" + wall++ + ".txt");
            } while (!next.createNewFile());
            current = next;
            prune(folder, current);
        }
        String text = take();
        try (FileOutputStream stream = new FileOutputStream(current, true)) {
            stream.write(text.getBytes("UTF-8"));
        } catch (IOException | SecurityException error) {
            restore(text);
            throw error;
        }
        return current;
    }

    private static void prune(File folder, File current) {
        String[] parts = folder.list((dir, name) -> name.matches("drive-[0-9]{13}\\.txt")
                && !name.equals(current.getName()));
        if (parts == null || parts.length < KEEP) return;
        Arrays.sort(parts);
        for (int i = 0; i <= parts.length - KEEP; i++) {
            File old = new File(folder, parts[i]);
            if (old.isFile() && !old.delete()) break;
        }
    }
}
