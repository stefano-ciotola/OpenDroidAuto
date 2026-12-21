package it.smg.hu.config;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class DriveJournalTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final DriveJournal queue = new DriveJournal();
    private static final long NOW = 1800000000000L;

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), "UTF-8");
    }

    @Test public void usbMustActuallyBeMounted() {
        String path = "/mnt/sdcard/usbdrive2/ODA-fork";
        List<String> mounts = Arrays.asList("/", "/mnt/sdcard", "/mnt/sdcard/usbdrive2");
        assertTrue(ODALog.verifiedUsb(path, mounts));
        assertFalse(ODALog.verifiedUsb(path, Collections.emptyList()));
        assertFalse(ODALog.verifiedUsb(path, Arrays.asList("/", "/mnt/sdcard")));
        assertFalse(ODALog.verifiedUsb("/mnt/sdcard/usbdrive20/ODA-fork", mounts));
        assertFalse(ODALog.verifiedUsb("/mnt/sdcard/ODA-fork", mounts));
        assertFalse(ODALog.verifiedUsb("/mnt/sdcard/usbdrive2", mounts));
    }

    @Test public void missingParentIsNotCreatedAndEventsSurviveRetry() throws Exception {
        File base = new File(temp.getRoot(), "stick");
        File logs = new File(base, "logs");
        queue.add("boot\n");
        try {
            queue.flush(logs, NOW);
            fail("unmounted");
        } catch (IOException expected) {
            assertFalse(base.exists());
            assertTrue(queue.pending());
        }
        assertTrue(base.mkdir());
        queue.add("ready\n");
        File out = queue.flush(logs, NOW);
        assertFalse(queue.pending());
        queue.add("voice\n");
        assertEquals(out, queue.flush(logs, NOW + 100));
        assertEquals("boot\nready\nvoice\n", read(out));
    }

    @Test public void overflowKeepsNewestAndReportsLoss() throws Exception {
        char[] full = new char[128 * 1024];
        Arrays.fill(full, 'x');
        queue.add(new String(full));
        queue.add("latest\n");
        queue.add(new String(full) + "!");
        assertEquals("omitted records: 2\nlatest\n", read(queue.flush(temp.getRoot(), NOW)));
        queue.add("discard on opt out");
        queue.clear();
        assertFalse(queue.pending());
    }

    @Test public void rotatesAndNeverOverwritesAnExistingName() throws Exception {
        File dir = temp.getRoot();
        File before = temp.newFile("drive-" + NOW + ".txt");
        queue.add("a");
        File first = queue.flush(dir, NOW);
        assertFalse(before.equals(first));
        try (RandomAccessFile file = new RandomAccessFile(first, "rw")) {
            file.setLength(2 * 1024 * 1024);
        }
        queue.add("b");
        File second = queue.flush(dir, NOW);
        assertFalse(first.equals(second));
        assertEquals("b", read(second));
        assertTrue(second.delete());
        queue.add("new mount");
        assertEquals("new mount", read(queue.flush(dir, NOW + 10)));
    }

    @Test public void prunesOnlyOldDriveFiles() throws Exception {
        File manual = temp.newFile("drive-notes.txt");
        File logcat = temp.newFile("logcat_19.txt");
        for (int i = 0; i < 13; i++) temp.newFile("drive-" + (NOW + i) + ".txt");
        queue.add("keep");
        File newest = queue.flush(temp.getRoot(), NOW + 20);
        assertEquals("keep", read(newest));
        assertTrue(manual.isFile() && logcat.isFile());
        assertFalse(new File(temp.getRoot(), "drive-" + (NOW + 1) + ".txt").exists());
        assertTrue(new File(temp.getRoot(), "drive-" + (NOW + 2) + ".txt").isFile());
        assertEquals(14, temp.getRoot().list().length);
    }
}
