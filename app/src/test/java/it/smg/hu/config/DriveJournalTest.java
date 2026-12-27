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

    @Test public void recognizesBothMountsAdvertisedByHonda() {
        String primary = "/mnt/sdcard/usbdrive";
        List<String> mounts = Arrays.asList("/", "/mnt/sdcard", primary, primary + "2");
        assertTrue(ODALog.verifiedUsb(primary + "/ODA-fork/logs", mounts));
        assertTrue(ODALog.verifiedUsb(primary + "2/ODA-fork/logs", mounts));
        assertFalse(ODALog.verifiedUsb(primary + "/ODA-fork/logs", Arrays.asList("/", "/mnt/sdcard")));
        assertFalse(ODALog.isHondaUsbMount(primary + "backup"));
        assertFalse(ODALog.isHondaUsbMount(primary + "2/subfolder"));
        assertFalse(ODALog.verifiedUsb(primary, mounts));
    }

    @Test public void eachNewPartIdentifiesItsWriterEvenAfterRemount() throws Exception {
        File usb = temp.newFolder("usb");
        DriveJournal trace = new DriveJournal("version\n");
        DriveStorage storage = new DriveStorage(new File(temp.getRoot(), "cache"));
        trace.add("first\n");
        File first = storage.write(trace, usb, NOW);
        trace.add("second\n");
        assertEquals(first, storage.write(trace, usb, NOW + 1));
        assertEquals("version\nfirst\nsecond\n", read(first));
        trace.add("offline\n");
        assertNull(storage.write(trace, null, NOW + 2));
        trace.add("new\n");
        assertEquals("version\nnew\n", read(storage.write(trace, usb, NOW + 3)));
        assertEquals("version\noffline\n", read(new File(usb, "drive-" + (NOW + 2) + ".txt")));
    }

    @Test public void unavailableCachePreservesRamUntilUsbReturns() throws Exception {
        DriveStorage storage = new DriveStorage(null);
        queue.add("start\n");
        try {
            storage.write(queue, null, NOW);
            fail("cache missing");
        } catch (IOException expected) {
            assertTrue(queue.pending());
            assertTrue(storage.offline());
        }
        assertEquals("start\n", read(storage.write(queue, temp.newFolder("usb"), NOW + 1000)));
        assertFalse(storage.offline());
        assertFalse(storage.backlog());
    }

    @Test public void brokenCacheDoesNotBlockLiveUsbAndCanRecover() throws Exception {
        File logs = temp.newFolder("usb");
        File cache = temp.newFile("blocked-cache");
        DriveStorage storage = new DriveStorage(cache);
        queue.add("start\n");
        File live = storage.write(queue, logs, NOW);
        assertEquals("start\n", read(live));
        assertTrue(storage.backlog());
        assertTrue(cache.delete());
        assertTrue(cache.mkdir());
        File old = new File(cache, "drive-" + (NOW - 1000) + ".txt");
        Files.write(old.toPath(), "old\n".getBytes("UTF-8"));
        queue.add("continue\n");
        assertEquals(live, storage.write(queue, logs, NOW + 1000));
        assertTrue(old.isFile());
        assertEquals("start\ncontinue\n", read(live));
        assertEquals("old\n", read(storage.write(queue, logs, NOW + 16000)));
        assertFalse(old.exists());
        assertFalse(storage.backlog());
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

    @Test public void tripLargerThanRamSurvivesUsbLossAndAppRestart() throws Exception {
        File cache = new File(temp.getRoot(), "cache");
        File logs = new File(temp.getRoot(), "logs");
        DriveStorage storage = new DriveStorage(cache);
        StringBuilder trip = new StringBuilder();
        char[] stats = new char[1400];
        Arrays.fill(stats, 'x');
        for (int i = 0; i < 690; i++) {
            String sample = i + " " + new String(stats) + "\n";
            queue.add(sample);
            trip.append(sample);
            assertNull(storage.write(queue, null, NOW + 10000L * i));
        }
        assertFalse(queue.pending());
        assertTrue(storage.backlog());
        assertFalse(logs.exists());
        DriveStorage restarted = new DriveStorage(cache);
        DriveJournal next = new DriveJournal();
        File recovered = restarted.write(next, logs, NOW + 7000000L);
        assertEquals(trip.toString(), read(recovered));
        assertEquals(0, cache.list().length);
        assertFalse(restarted.backlog());
        next.add("online\n");
        assertEquals("online\n", read(restarted.write(next, logs, NOW + 7001000L)));
        assertEquals(2, logs.list().length);
    }

    @Test public void failedUsbExportRetainsCacheAndAvoidsNameCollision() throws Exception {
        File cache = new File(temp.getRoot(), "cache");
        DriveStorage storage = new DriveStorage(cache);
        File unavailable = temp.newFile("unavailable");
        queue.add("first\n");
        assertNull(storage.write(queue, null, NOW));
        queue.add("second\n");
        assertNull(storage.write(queue, unavailable, NOW + 1));
        assertEquals(1, cache.list().length);
        File logs = temp.newFolder("usb");
        File existing = new File(logs, "drive-" + NOW + ".txt");
        assertTrue(existing.createNewFile());
        File result = storage.write(queue, logs, NOW + 2);
        assertEquals("first\nsecond\n", read(result));
        assertEquals("", read(existing));
        assertEquals(0, cache.list().length);
        assertEquals(2, logs.list().length);
    }

    @Test public void sameMountAfterOutageStartsANewPart() throws Exception {
        File usb = temp.newFolder("usb");
        DriveStorage storage = new DriveStorage(new File(temp.getRoot(), "cache"));
        queue.add("before\n");
        File before = storage.write(queue, usb, NOW);
        queue.add("offline\n");
        assertNull(storage.write(queue, null, NOW + 1000));
        queue.add("online\n");
        File after = storage.write(queue, usb, NOW + 2000);
        assertNotEquals(before, after);
        assertEquals("before\n", read(before));
        assertEquals("offline\n", read(new File(usb, "drive-" + (NOW + 1000) + ".txt")));
        assertEquals("online\n", read(after));
        assertEquals(3, usb.list().length);
    }

    @Test public void cacheIsBoundedAndOtherFilesAreUntouched() throws Exception {
        File cache = temp.newFolder("cache");
        File keep = new File(cache, "other.txt");
        assertTrue(keep.createNewFile());
        for (int i = 0; i < 4; i++) {
            queue.add("batch\n");
            File part = queue.cache(cache, NOW + i);
            try (RandomAccessFile file = new RandomAccessFile(part, "rw")) {
                file.setLength(2 * 1024 * 1024);
            }
        }
        assertTrue(keep.isFile());
        assertEquals(3, cache.list().length);
        assertFalse(new File(cache, "drive-" + NOW + ".txt").exists());
    }

    @Test public void remountUnderDifferentPathKeepsOfflineAndLiveEvents() throws Exception {
        File first = temp.newFolder("first");
        File second = temp.newFolder("second");
        File cache = new File(temp.getRoot(), "cache");
        DriveStorage storage = new DriveStorage(cache);
        queue.add("before\n");
        assertEquals("before\n", read(storage.write(queue, first, NOW)));
        assertFalse(cache.exists());
        queue.add("during\n");
        assertNull(storage.write(queue, null, NOW + 1));
        queue.add("after\n");
        assertEquals("after\n", read(storage.write(queue, second, NOW + 2)));
        assertEquals("during\n", read(new File(second, "drive-" + (NOW + 1) + ".txt")));
        assertEquals(0, cache.list().length);
        assertFalse(storage.backlog());
    }

    @Test public void importingCacheProtectsLiveFileAfterHondaClockReset() throws Exception {
        File usb = temp.newFolder("usb");
        for (int i = 0; i < DriveJournal.KEEP; i++) {
            assertTrue(new File(usb, "drive-" + (NOW + i) + ".txt").createNewFile());
        }
        DriveStorage storage = new DriveStorage(new File(temp.getRoot(), "cache"));
        queue.add("previous trip\n");
        assertNull(storage.write(queue, null, NOW + 100));
        queue.add("cold boot\n");
        File live = storage.write(queue, usb, 1356998407219L);
        assertEquals("cold boot\n", read(live));
        assertEquals("previous trip\n", read(new File(usb, "drive-" + (NOW + 100) + ".txt")));
        assertEquals(DriveJournal.KEEP, usb.list().length);
        queue.add("time corrected\n");
        assertEquals(live, storage.write(queue, usb, NOW + 200));
        assertEquals("cold boot\ntime corrected\n", read(live));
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
