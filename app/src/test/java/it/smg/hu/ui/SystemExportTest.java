package it.smg.hu.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class SystemExportTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final SystemExport.Listener QUIET = new SystemExport.Listener() {
        @Override
        public void onProgress(int files, long bytes) {
        }

        @Override
        public void onDone(File folder, int files, long bytes, int skipped, String error) {
        }
    };

    @Test
    public void theMountPointIsTheLongestParent() {
        final List<String> mounts = Arrays.asList("/", "/mnt/sdcard", "/mnt/sdcard/usbdrive2", "/mnt/sdcard/usb");
        assertEquals("/mnt/sdcard/usbdrive2", SystemExport.mountPointOf("/mnt/sdcard/usbdrive2/ODA-fork", mounts));
        assertEquals("/mnt/sdcard/usbdrive2", SystemExport.mountPointOf("/mnt/sdcard/usbdrive2", mounts));
        // The stick missing: its empty mount point sits on the head unit's own storage.
        assertEquals("/mnt/sdcard", SystemExport.mountPointOf("/mnt/sdcard/usbdrive3/ODA-fork", mounts));
        assertEquals("/", SystemExport.mountPointOf("/data/local", mounts));
        assertNull(SystemExport.mountPointOf("/data/local", Arrays.asList("/mnt")));
    }

    @Test
    public void copiesTheFilesAndListsTheLinksInsteadOfFollowingThem() throws Exception {
        final File source = temp.newFolder("system");
        write(new File(source, "app/EcNcService.apk"), "apk");
        write(new File(source, "lib/hw/audio.primary.so"), "lib");
        final boolean linked = link(new File(source, "app/EcNcService.apk"), new File(source, "app/link.apk"))
                && link(new File(source, "lib"), new File(source, "vendor"));
        final File target = new File(temp.getRoot(), "out");

        final SystemExport export = new SystemExport(QUIET, new AtomicBoolean());
        export.copyTree(source, target);

        assertEquals("apk", read(new File(target, "app/EcNcService.apk")));
        assertEquals("lib", read(new File(target, "lib/hw/audio.primary.so")));
        assertEquals(2, export.files());
        assertEquals(6, export.bytes());
        assertTrue(export.skipped().isEmpty());
        if (linked) {
            assertEquals(2, export.links().size());
            assertFalse(new File(target, "app/link.apk").exists());
            assertFalse(new File(target, "vendor").exists());
        }
    }

    @Test
    public void stopsWhenAsked() throws Exception {
        final File source = temp.newFolder("system");
        write(new File(source, "build.prop"), "x");
        final SystemExport export = new SystemExport(QUIET, new AtomicBoolean(true));
        try {
            export.copyTree(source, new File(temp.getRoot(), "out"));
            fail("not stopped");
        } catch (IOException e) {
            assertEquals(SystemExport.STOPPED, e.getMessage());
        }
        assertEquals(0, export.files());
    }

    private static boolean link(File target, File link) throws InterruptedException {
        try {
            return new ProcessBuilder("ln", "-s", target.getAbsolutePath(), link.getAbsolutePath())
                    .start().waitFor() == 0;
        } catch (IOException e) {
            return false; // no ln here: the links part is skipped
        }
    }

    private static void write(File file, String text) throws IOException {
        assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
        final OutputStream out = new FileOutputStream(file);
        try {
            out.write(text.getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static String read(File file) throws IOException {
        final InputStream in = new FileInputStream(file);
        try {
            final byte[] bytes = new byte[(int) file.length()];
            int done = 0;
            while (done < bytes.length) {
                final int read = in.read(bytes, done, bytes.length - done);
                if (read < 0) {
                    break;
                }
                done += read;
            }
            return new String(bytes, 0, done, "UTF-8");
        } finally {
            in.close();
        }
    }
}
