package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class InterruptionMarkTest {

    /** The preferences: they outlive the mark, as they outlive a run of the application. */
    private static final class FakeStore implements InterruptionMark.Store {
        boolean open;
        boolean owed;
        int writes;

        @Override
        public boolean open() {
            return open;
        }

        @Override
        public void open(boolean value) {
            open = value;
            writes++;
        }

        @Override
        public boolean owed() {
            return owed;
        }

        @Override
        public void owed(boolean value) {
            owed = value;
            writes++;
        }
    }

    private static final int NAVI = InterruptionMark.STREAM_INTERRUPT_NAVI;
    private static final int MUSIC = 3;

    @Test
    public void onlyTheInterruptionStreamsCount() {
        assertTrue(InterruptionMark.counts(12));
        assertTrue(InterruptionMark.counts(15));
        assertFalse(InterruptionMark.counts(13));
        assertFalse(InterruptionMark.counts(14));
        assertFalse(InterruptionMark.counts(MUSIC));
        assertFalse(InterruptionMark.counts(10));
    }

    @Test
    public void aVoiceThatStartsAndEndsLeavesNoMark() {
        final FakeStore store = new FakeStore();
        final InterruptionMark mark = new InterruptionMark(store);
        assertFalse(mark.atStart());
        mark.onPlay(NAVI);
        assertTrue(store.open);
        mark.onClosed(NAVI);
        assertFalse(store.open);
        assertFalse(store.owed);
        // The next run finds nothing.
        assertFalse(new InterruptionMark(store).atStart());
    }

    @Test
    public void theMusicLeavesNoMarkAndWritesNothing() {
        final FakeStore store = new FakeStore();
        final InterruptionMark mark = new InterruptionMark(store);
        mark.atStart();
        final int before = store.writes;
        mark.onPlay(MUSIC);
        mark.onClosed(MUSIC);
        assertEquals(before, store.writes);
        assertFalse(store.open);
    }

    @Test
    public void aRunThatEndsWithAVoiceOpenLeavesADebtForTheNext() {
        final FakeStore store = new FakeStore();
        final InterruptionMark died = new InterruptionMark(store);
        died.atStart();
        died.onPlay(NAVI);
        // The process ends here: no onClosed.
        final InterruptionMark next = new InterruptionMark(store);
        assertTrue(next.atStart());
        assertTrue(next.owed());
        assertFalse("the mark is this run's from now on", store.open);
        next.paid();
        assertFalse(next.owed());
        assertFalse(new InterruptionMark(store).atStart());
    }

    @Test
    public void aDebtThatCouldNotBePaidIsStillThereAtTheNextStart() {
        final FakeStore store = new FakeStore();
        final InterruptionMark died = new InterruptionMark(store);
        died.atStart();
        died.onPlay(NAVI);
        final InterruptionMark second = new InterruptionMark(store);
        assertTrue(second.atStart());
        // Not paid (the service did not answer), and this run plays and ends a voice of its own.
        second.onPlay(NAVI);
        second.onClosed(NAVI);
        assertTrue(second.owed());
        final InterruptionMark third = new InterruptionMark(store);
        assertTrue(third.atStart());
    }

    @Test
    public void twoVoicesAtOnceAreOneMarkUntilBothEnd() {
        final FakeStore store = new FakeStore();
        final InterruptionMark mark = new InterruptionMark(store);
        mark.atStart();
        mark.onPlay(NAVI);
        mark.onPlay(12);
        assertEquals(2, mark.openNow());
        mark.onClosed(NAVI);
        assertTrue(store.open);
        mark.onClosed(12);
        assertFalse(store.open);
        // One close too many changes nothing.
        mark.onClosed(12);
        assertEquals(0, mark.openNow());
        assertFalse(store.open);
    }
}
