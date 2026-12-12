package it.smg.hu.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;

public class ODALogTest {

    @Test
    public void resolveWritableLogBaseDirReturnsExistingDirectory() throws Exception {
        File root = createTempDir("oda_log_existing");
        try {
            File resolved = ODALog.resolveWritableLogBaseDir(root);
            assertEquals(root, resolved);
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void resolveWritableLogBaseDirCreatesMissingLeafUnderExistingParent() throws Exception {
        File root = createTempDir("oda_log_leaf");
        try {
            File target = new File(root.getAbsolutePath() + File.separator + "ODA" + File.separator);
            File resolved = ODALog.resolveWritableLogBaseDir(target);
            assertEquals(target, resolved);
            assertTrue(resolved != null && resolved.isDirectory());
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void resolveWritableLogBaseDirDoesNotCreateMissingParentMountpoint() throws Exception {
        File root = createTempDir("oda_log_mount");
        try {
            File missingParent = new File(root, "unmounted");
            File target = new File(missingParent, "ODA");
            File resolved = ODALog.resolveWritableLogBaseDir(target);
            assertNull(resolved);
            assertFalse(missingParent.exists());
            assertFalse(target.exists());
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void resolveWritableLogBaseDirRejectsRegularFile() throws Exception {
        File root = createTempDir("oda_log_file");
        try {
            File regularFile = new File(root, "not-a-dir");
            assertTrue(regularFile.createNewFile());
            assertNull(ODALog.resolveWritableLogBaseDir(regularFile));
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void resolveWritableLogBaseDirRejectsNullAndEmptyPath() {
        assertNull(ODALog.resolveWritableLogBaseDir(null));
        assertNull(ODALog.resolveWritableLogBaseDir(new File("")));
    }

    @Test
    public void pruneOldLogsKeepsTheLastDrivesWithTheirParts() throws Exception {
        File root = createTempDir("oda_log_prune");
        try {
            for (int drive = 1; drive <= 14; drive++) {
                assertTrue(new File(root, "logcat_" + (1000 + drive) + ".txt").createNewFile());
            }
            assertTrue(new File(root, "logcat_1001.txt.1").createNewFile());
            assertTrue(new File(root, "logcat_1014.txt.2").createNewFile());
            assertTrue(new File(root, "logcat.pid").createNewFile());
            assertTrue(new File(root, "notes.txt").createNewFile());

            ODALog.pruneOldLogs(root);

            // 11 drives stay (the new one makes 12): 1004..1014, parts included.
            assertFalse(new File(root, "logcat_1001.txt").exists());
            assertFalse(new File(root, "logcat_1001.txt.1").exists());
            assertFalse(new File(root, "logcat_1003.txt").exists());
            assertTrue(new File(root, "logcat_1004.txt").exists());
            assertTrue(new File(root, "logcat_1014.txt.2").exists());
            assertTrue(new File(root, "logcat.pid").exists());
            assertTrue(new File(root, "notes.txt").exists());
            assertEquals(14, root.list().length);
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void pruneOldLogsLeavesFewDrivesAlone() throws Exception {
        File root = createTempDir("oda_log_few");
        try {
            for (int drive = 1; drive <= 5; drive++) {
                assertTrue(new File(root, "logcat_" + drive + ".txt").createNewFile());
            }
            ODALog.pruneOldLogs(root);
            assertEquals(5, root.list().length);
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void mountPointIsTheLongestParent() {
        final java.util.List<String> mounts = java.util.Arrays.asList("/", "/mnt/sdcard", "/mnt/sdcard/usbdrive2");
        assertEquals("/mnt/sdcard/usbdrive2", ODALog.mountPointOf("/mnt/sdcard/usbdrive2/ODA-fork", mounts));
        assertEquals("/mnt/sdcard", ODALog.mountPointOf("/mnt/sdcard/usbdrive20", mounts));
        assertEquals("/", ODALog.mountPointOf("/data", mounts));
    }

    private static File createTempDir(String prefix) throws Exception {
        File dir = File.createTempFile(prefix, "");
        if (!dir.delete() || !dir.mkdirs()) {
            throw new IllegalStateException("Unable to create temp directory: " + dir);
        }
        return dir;
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }
}
