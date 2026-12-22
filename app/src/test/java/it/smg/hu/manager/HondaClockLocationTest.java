package it.smg.hu.manager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HondaClockLocationTest {
    /** The Honda setting and the app's saved copy, in memory. */
    private static final class FakeStore implements HondaClockLocation.Store {
        String value;
        String saved;
        int writes;
        int notifications;
        boolean failReads;
        boolean failWrites;
        boolean failSave;

        FakeStore(String value) {
            this.value = value;
        }

        @Override public String read() throws Exception {
            if (failReads) throw new SecurityException("no access");
            return value;
        }

        @Override public void write(String v) throws Exception {
            if (failWrites) throw new SecurityException("no access");
            value = v;
            writes++;
        }

        @Override public void notifyChanged() {
            notifications++;
        }

        @Override public String savedValue() {
            return saved;
        }

        @Override public void saveValue(String v) {
            if (failSave) throw new IllegalStateException("Disk full");
            saved = v;
        }
    }

    @Test
    public void failedBackupLeavesTheFactoryClockAlone() {
        FakeStore store = new FakeStore("2");
        store.failSave = true;
        HondaClockLocation clock = new HondaClockLocation(store);
        clock.hide();
        assertEquals(0, store.writes);
        assertEquals(0, store.notifications);
        assertEquals("2", store.value);
    }

    @Test
    public void hidesDuringTheProjectionAndPutsTheUsersChoiceBack() {
        FakeStore store = new FakeStore("2"); // left upper
        HondaClockLocation clock = new HondaClockLocation(store);

        clock.hide();
        assertEquals("0", store.value);
        assertEquals("2", store.saved);
        assertEquals(1, store.notifications);
        assertEquals("2>0 ok", clock.status());

        clock.restore();
        assertEquals("2", store.value);
        assertNull(store.saved);
        assertEquals(2, store.notifications);
        assertEquals("0>2 ok", clock.status());
    }

    @Test
    public void hidingAgainChangesNothing() {
        FakeStore store = new FakeStore("1");
        HondaClockLocation clock = new HondaClockLocation(store);

        clock.hide();
        clock.hide();
        clock.hide();
        assertEquals(1, store.writes);
        assertEquals("1", store.saved);
        assertEquals("off, was 1", clock.status());
    }

    @Test
    public void aClockTheUserTurnedOffStaysOff() {
        FakeStore store = new FakeStore("0");
        HondaClockLocation clock = new HondaClockLocation(store);

        clock.hide();
        clock.restore();
        assertEquals("0", store.value);
        assertEquals(0, store.writes);
        assertNull(store.saved);
        assertEquals("already off", clock.status());
    }

    @Test
    public void aSettingNeverChangedComesBackAsTheFactoryValue() {
        FakeStore store = new FakeStore(null);
        HondaClockLocation clock = new HondaClockLocation(store);

        clock.hide();
        assertEquals("0", store.value);
        clock.restore();
        assertEquals("1", store.value);
    }

    @Test
    public void theNextStartPutsBackAClockLeftOff() {
        FakeStore store = new FakeStore("3");
        new HondaClockLocation(store).hide(); // then the app dies

        HondaClockLocation next = new HondaClockLocation(store);
        next.restore();
        assertEquals("3", store.value);
        assertNull(store.saved);
        next.restore();
        assertEquals(1 + 1, store.writes);
    }

    @Test
    public void aFailureIsReportedAndLeavesTheSettingAlone() {
        FakeStore store = new FakeStore("1");
        store.failReads = true;
        HondaClockLocation clock = new HondaClockLocation(store);

        clock.hide();
        assertEquals("1", store.value);
        assertNull(store.saved);
        assertTrue(clock.status().startsWith("hide SecurityException"));

        store.failReads = false;
        store.failWrites = true;
        clock.hide();
        assertEquals("1", store.value);
        assertTrue(clock.status().startsWith("hide SecurityException"));
        // The value was kept before the failed write: putting it back is harmless.
        store.failWrites = false;
        clock.restore();
        assertEquals("1", store.value);
        assertNull(store.saved);
    }
}
