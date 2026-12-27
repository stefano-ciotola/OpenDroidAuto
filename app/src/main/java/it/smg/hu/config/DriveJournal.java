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
    static final int KEEP = 12;
    private ArrayDeque<String> records = new ArrayDeque<>();
    private int chars;
    private int dropped;
    private File current;
    private File cached;
    private int generation;
    private final String header;

    DriveJournal() { this(""); }

    DriveJournal(String header) { this.header = header; }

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

    private static final class Batch {
        final ArrayDeque<String> lines;
        final int dropped;
        final int generation;

        Batch(ArrayDeque<String> lines, int dropped, int generation) {
            this.lines = lines;
            this.dropped = dropped;
            this.generation = generation;
        }
    }

    private synchronized Batch take() {
        Batch batch = new Batch(records, dropped, generation);
        records = new ArrayDeque<>();
        chars = dropped = 0;
        return batch;
    }

    synchronized boolean pending() { return chars > 0 || dropped > 0; }

    synchronized void clear() {
        generation++;
        records.clear();
        chars = dropped = 0;
    }

    // Keep individual record boundaries. Combining a failed batch into a single
    // entry previously let one eviction discard almost the entire trip.
    private synchronized void restore(Batch batch) {
        if (batch.generation != generation) return;
        dropped += batch.dropped;
        while (!batch.lines.isEmpty()) {
            String line = batch.lines.removeLast();
            if (chars + line.length() > CAPACITY) {
                dropped += batch.lines.size() + 1;
                return;
            }
            records.addFirst(line);
            chars += line.length();
        }
    }

    File flush(File folder, long wall) throws IOException {
        return write(folder, wall, false);
    }

    File cache(File folder, long wall) throws IOException {
        // Start a fresh USB part after an outage. A remount at the same path
        // does not guarantee that the old file still belongs to this writer.
        current = null;
        return write(folder, wall, true);
    }

    // Single background writer. Never hold the audio producer lock during I/O.
    private File write(File folder, long wall, boolean offline) throws IOException {
        File target = offline ? cached : current;
        if (!pending()) return target;
        if (!folder.isDirectory() && !folder.mkdir() && !folder.isDirectory()) {
            throw new IOException("Log folder unavailable");
        }
        if (target == null || !folder.equals(target.getParentFile()) || !target.isFile()
                || target.length() >= PART_BYTES) {
            do {
                target = new File(folder, "drive-" + wall++ + ".txt");
            } while (!target.createNewFile());
            if (offline) cached = target;
            else current = target;
            prune(folder, target, offline ? 2 : KEEP, null);
        }
        boolean empty = target.length() == 0;
        Batch batch = take();
        try (FileOutputStream stream = new FileOutputStream(target, true)) {
            StringBuilder text = new StringBuilder();
            if (empty) text.append(header);
            if (batch.dropped > 0) text.append("omitted records: ").append(batch.dropped).append('\n');
            for (String line : batch.lines) text.append(line);
            stream.write(text.toString().getBytes("UTF-8"));
            stream.getFD().sync();
        } catch (IOException | RuntimeException error) {
            restore(batch);
            throw error;
        }
        return target;
    }

    void pruneAfterExport(File folder, File recovered) {
        // Honda can boot with its clock in 2013. The current trace can sort
        // before every previous trip even when it was just written.
        File active = current != null && folder.equals(current.getParentFile())
                && current.isFile() ? current : null;
        prune(folder, recovered, KEEP, active);
    }

    private static void prune(File folder, File newest, int keep, File active) {
        String[] parts = folder.list((dir, name) -> name.matches("drive-[0-9]{13}\\.txt")
                && !name.equals(newest.getName())
                && (active == null || !name.equals(active.getName())));
        if (active != null) keep--;
        if (parts == null || parts.length < keep) return;
        Arrays.sort(parts);
        for (int i = 0; i <= parts.length - keep; i++) {
            File old = new File(folder, parts[i]);
            if (old.isFile() && !old.delete()) break;
        }
    }
}
