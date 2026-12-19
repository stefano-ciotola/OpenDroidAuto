package it.smg.hu.manager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AutoStartTest {

    /** The settings, as fields; shared by two AutoStart objects it stands for the app being closed. */
    private static final class Fields implements AutoStart.Memory {
        long[] used;

        @Override
        public long[] used() {
            return used;
        }

        @Override
        public void used(long bootAt, long elapsed, long slept) {
            used = new long[]{bootAt, elapsed, slept};
        }
    }

    // The head unit booted at wall time BOOT; it has not slept unless a test says so.
    private static final long BOOT = 1_765_000_000_000L;

    private static AutoStart.Now at(long elapsed) {
        return new AutoStart.Now(BOOT + elapsed, elapsed, elapsed);
    }

    private static AutoStart.Now afterSleeping(long elapsed, long slept) {
        return new AutoStart.Now(BOOT + elapsed, elapsed, elapsed - slept);
    }

    @Test
    public void theFirstTimeTheBoxIsReadyItStarts() {
        final AutoStart auto = new AutoStart(new Fields());
        assertTrue(auto.onReady(at(40_000), true));
    }

    @Test
    public void notWhenTheSettingIsOffOrSomethingRuns() {
        final AutoStart auto = new AutoStart(new Fields());
        assertFalse(auto.onReady(at(40_000), false));
        // Nothing was used: the next time it is wanted, it starts.
        assertTrue(auto.onReady(at(50_000), true));
    }

    @Test
    public void leavingTheProjectionDoesNotStartItAgain() {
        final AutoStart auto = new AutoStart(new Fields());
        assertTrue(auto.onReady(at(40_000), true));
        auto.onSessionStarted(at(41_000));
        // The driver presses Exit; the box re-enumerates in two seconds.
        auto.onDetached(at(600_000));
        assertFalse(auto.onReady(at(602_000), true));
    }

    @Test
    public void aSessionStartedByHandUsesTheArrivalToo() {
        final AutoStart auto = new AutoStart(new Fields());
        auto.onSessionStarted(at(30_000));
        auto.onDetached(at(300_000));
        assertFalse(auto.onReady(at(303_000), true));
    }

    @Test
    public void theBoxAwayTenSecondsOrMoreStartsAgain() {
        final AutoStart auto = new AutoStart(new Fields());
        assertTrue(auto.onReady(at(40_000), true));
        auto.onDetached(at(600_000));
        assertTrue(auto.onReady(at(600_000 + AutoStart.AWAY_MS), true));
    }

    @Test
    public void theAbsenceCountsFromTheFirstDetach() {
        // Ignition off at 600 s, on again a minute later: the box comes back,
        // switches to accessory mode (one more detach) and is ready at 663 s.
        final AutoStart auto = new AutoStart(new Fields());
        assertTrue(auto.onReady(at(40_000), true));
        auto.onDetached(at(600_000));
        auto.onDetached(at(661_000));
        assertTrue(auto.onReady(at(663_000), true));
    }

    @Test
    public void aReadyBoxClearsAnOldAbsence() {
        final AutoStart auto = new AutoStart(new Fields());
        assertTrue(auto.onReady(at(40_000), true));
        auto.onSessionStarted(at(41_000));
        // A glitch while the projection runs: ready again with nothing wanted.
        auto.onDetached(at(100_000));
        assertFalse(auto.onReady(at(102_000), false));
        // Minutes later the driver leaves and the box re-enumerates.
        auto.onDetached(at(900_000));
        assertFalse(auto.onReady(at(902_000), true));
    }

    @Test
    public void afterTheHeadUnitSleptItStartsAgain() {
        final AutoStart auto = new AutoStart(new Fields());
        assertTrue(auto.onReady(at(40_000), true));
        // Car off for an hour without any detach seen: the head unit slept.
        assertTrue(auto.onReady(afterSleeping(3_700_000, 3_600_000), true));
    }

    @Test
    public void afterARestartItStartsAgain() {
        final Fields fields = new Fields();
        assertTrue(new AutoStart(fields).onReady(at(900_000), true));
        // A new boot a day later: elapsed time starts again from zero.
        final long nextBoot = BOOT + 86_400_000L;
        assertTrue(new AutoStart(fields).onReady(new AutoStart.Now(nextBoot + 40_000, 40_000, 40_000), true));
    }

    @Test
    public void aRestartIsSeenEvenLaterInTheBoot() {
        final Fields fields = new Fields();
        assertTrue(new AutoStart(fields).onReady(at(40_000), true));
        // The next boot is ready later after boot than the first one was.
        final long nextBoot = BOOT + 86_400_000L;
        assertTrue(new AutoStart(fields).onReady(new AutoStart.Now(nextBoot + 60_000, 60_000, 60_000), true));
    }

    @Test
    public void closingTheAppDoesNotStartItAgain() {
        final Fields fields = new Fields();
        final AutoStart before = new AutoStart(fields);
        assertTrue(before.onReady(at(40_000), true));
        before.onSessionStarted(at(41_000));
        // The app is closed (its process ends) and the box re-enumerates.
        assertFalse(new AutoStart(fields).onReady(at(600_000), true));
    }

    @Test
    public void rightAfterAColdStartItWaitsForTheHeadUnitToSettle() {
        // 18 December 2026: the box was ready eight seconds after the home screen, some eighty after the start.
        assertEquals(AutoStart.BOOT_SETTLE_MS - 80_000L, AutoStart.settleLeftMs(80_000L));
        assertEquals(1L, AutoStart.settleLeftMs(AutoStart.BOOT_SETTLE_MS - 1));
        assertEquals(0L, AutoStart.settleLeftMs(AutoStart.BOOT_SETTLE_MS));
        // The usual case, a head unit that has been up for days (it sleeps, it does not restart): no wait.
        assertEquals(0L, AutoStart.settleLeftMs(12L * 86_400_000L));
        // A clock that says less than nothing waits the whole time, no more.
        assertEquals(AutoStart.BOOT_SETTLE_MS, AutoStart.settleLeftMs(-5L));
    }

    @Test
    public void earlyTransportFailureGetsOneMoreStartOnTheSameArrival() {
        AutoStart auto = new AutoStart(new Fields());
        auto.onSessionStarted(at(37_000));
        auto.allowRetry(38_000);
        auto.onDetached(at(39_000));
        assertTrue(auto.onReady(at(46_000), true));
        assertFalse(auto.onReady(at(46_010), true));
    }

    @Test
    public void expiredOrCancelledRetryCannotReopenPlayer() {
        AutoStart auto = new AutoStart(new Fields());
        auto.onSessionStarted(at(1000));
        auto.allowRetry(2000);
        auto.cancelRetry();
        assertFalse(auto.onReady(at(3000), true));
        auto.allowRetry(4000);
        assertFalse(auto.onReady(at(4001 + UsbReconnect.WINDOW_MS), true));
    }
}
