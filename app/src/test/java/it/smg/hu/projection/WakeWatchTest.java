package it.smg.hu.projection;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WakeWatchTest {

    @Test
    public void aRecordingThatNeverSleptCanAlwaysBeClosed() {
        final WakeWatch watch = new WakeWatch();
        watch.onStart(120000);
        assertTrue(watch.awake(120000));
        for (int i = 0; i < 100; i++) {
            // The two clocks are read one after the other: a millisecond of difference is not a sleep.
            watch.onRead(120000 + (i % 2));
            assertTrue(watch.awake(120001));
        }
    }

    @Test
    public void closedInTheMomentTheHeadUnitWakesItIsNotAwakeYet() {
        final WakeWatch watch = new WakeWatch();
        watch.onStart(120000);
        watch.onRead(120000);
        // The car was switched off for an hour; nothing has been read since.
        final long slept = 120000 + 3600000;
        assertFalse(watch.awake(slept));
    }

    @Test
    public void itIsAwakeAfterAFewReadsOfNewSound() {
        final WakeWatch watch = new WakeWatch();
        watch.onStart(0);
        watch.onRead(0);
        final long slept = 3600000;
        // The first read after the sleep may still be sound from before it.
        watch.onRead(slept);
        assertFalse(watch.awake(slept));
        for (int i = 1; i < WakeWatch.FRESH_READS; i++) {
            watch.onRead(slept);
            assertFalse("after " + i + " fresh reads", watch.awake(slept));
        }
        watch.onRead(slept);
        assertTrue(watch.awake(slept));
    }

    @Test
    public void aSecondSleepStartsTheCountAgain() {
        final WakeWatch watch = new WakeWatch();
        watch.onStart(0);
        long slept = 60000;
        for (int i = 0; i <= WakeWatch.FRESH_READS; i++) {
            watch.onRead(slept);
        }
        assertTrue(watch.awake(slept));
        slept += 60000;
        assertFalse(watch.awake(slept));
        watch.onRead(slept);
        assertFalse(watch.awake(slept));
    }

    @Test
    public void aShortDriftBetweenTheClocksIsNotASleep() {
        final WakeWatch watch = new WakeWatch();
        watch.onStart(1000);
        watch.onRead(1000 + WakeWatch.SLEPT_STEP_MS - 1);
        assertTrue(watch.awake(1000 + WakeWatch.SLEPT_STEP_MS - 1));
    }
}
