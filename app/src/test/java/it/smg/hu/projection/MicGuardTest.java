package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MicGuardTest {

    // What the head unit's files said in the car (kernel 3.1).
    private static final String RUNNING = "state: RUNNING\nowner_pid   : 114\ntrigger_time: 5236.250183105\n"
            + "tstamp      : 5262.041961669\ndelay       : 120\navail       : 120\navail_max   : 256\n-----\n"
            + "hw_ptr      : 412664\nappl_ptr    : 412544\n";
    private static final String SUSPENDED = "state: SUSPENDED\nowner_pid   : 114\ntrigger_time: 5236.250183105\n";

    /** The devices over a clock that only pause() moves. */
    private static final class Car implements MicGuard.Probe {
        long now;
        /** The microphone is open until this time (Long.MAX_VALUE: for ever). */
        long micOpenUntil;
        boolean micSuspended;
        /** A suspended microphone wakes at this time (a read recovered it). */
        long micWakesAt = Long.MAX_VALUE;
        boolean fallbackOpen;
        boolean readable = true;
        /** What asking the sound server does: the microphone closes this long after, -1 for never. */
        long releaseClosesAfter = -1;
        boolean releaseAnswers = true;
        int releases;
        /** The microphone opens at this time (a recording of ours shows up). */
        long micOpensAt = Long.MAX_VALUE;

        @Override
        public MicDevice.Pcm microphone() {
            if (!readable) {
                return MicDevice.Pcm.unknown();
            }
            if (now < micOpenUntil || now >= micOpensAt) {
                return MicDevice.parse(micSuspended && now < micWakesAt ? SUSPENDED : RUNNING);
            }
            return MicDevice.Pcm.closed();
        }

        @Override
        public MicDevice.Pcm fallback() {
            if (!readable) {
                return MicDevice.Pcm.unknown();
            }
            return fallbackOpen ? MicDevice.parse(RUNNING) : MicDevice.Pcm.closed();
        }

        @Override
        public boolean release() {
            releases++;
            if (releaseAnswers && releaseClosesAfter >= 0) {
                micOpenUntil = now + releaseClosesAfter;
            }
            return releaseAnswers;
        }

        @Override
        public void pause(long ms) {
            now += ms;
        }
    }

    @Test
    public void theStatusFilesAreRead() {
        final MicDevice.Pcm running = MicDevice.parse(RUNNING);
        assertTrue(running.known);
        assertTrue(running.open);
        assertTrue(running.running());
        assertFalse(running.suspended());
        assertEquals(114, running.ownerPid);
        assertEquals("RUNNING pid 114", running.describe());

        final MicDevice.Pcm suspended = MicDevice.parse(SUSPENDED);
        assertTrue(suspended.open);
        assertTrue(suspended.suspended());
        assertEquals("SUSPENDED pid 114", suspended.describe());

        final MicDevice.Pcm closed = MicDevice.parse("closed\n");
        assertTrue(closed.known);
        assertFalse(closed.open);
        assertEquals("closed", closed.describe());

        // Not readable, empty, or worded in a way this does not know: nothing is decided on it.
        assertFalse(MicDevice.parse(null).known);
        assertFalse(MicDevice.parse("").known);
        assertFalse(MicDevice.parse("something else\n").known);
        assertEquals("?", MicDevice.parse(null).describe());
        // A state without an owner is still a state.
        assertTrue(MicDevice.parse("state: XRUN\n").open);
        assertEquals("XRUN", MicDevice.parse("state: XRUN\n").describe());
    }

    @Test
    public void aFreeMicrophoneIsOpenedAtOnce() {
        final Car car = new Car();
        final MicGuard.Before before = MicGuard.before(car);
        assertEquals(MicGuard.Before.FREE, before.verdict);
        assertFalse(before.blocked());
        assertEquals(0, car.now);
        assertEquals(0, car.releases);
        assertEquals("", before.describe());
    }

    @Test
    public void aRecordingOfOursThatIsStillClosingIsWaitedFor() {
        final Car car = new Car();
        car.micOpenUntil = 120;
        final MicGuard.Before before = MicGuard.before(car);
        assertEquals(MicGuard.Before.FREE, before.verdict);
        assertEquals(125, car.now);
        assertEquals(0, car.releases);
    }

    @Test
    public void aRecordingThatNeverEndedIsReleasedWhileAwake() {
        final Car car = new Car();
        car.micOpenUntil = Long.MAX_VALUE;
        car.releaseClosesAfter = 60;
        final MicGuard.Before before = MicGuard.before(car);
        assertEquals(MicGuard.Before.FREED, before.verdict);
        assertFalse(before.blocked());
        assertEquals(1, car.releases);
        assertEquals("freed a stuck recording", before.describe());
    }

    @Test
    public void whatTheSoundServerDoesNotLetGoBlocksTheOpening() {
        final Car car = new Car();
        car.micOpenUntil = Long.MAX_VALUE;
        // Asked, and nothing closes.
        MicGuard.Before before = MicGuard.before(car);
        assertEquals(MicGuard.Before.HELD, before.verdict);
        assertTrue(before.blocked());
        assertEquals(1, car.releases);
        assertEquals("microphone held: RUNNING pid 114", before.describe());
        assertEquals(MicGuard.CLOSING_WAIT_MS + MicGuard.RELEASE_WAIT_MS, car.now);

        // It cannot even be asked.
        final Car mute = new Car();
        mute.micOpenUntil = Long.MAX_VALUE;
        mute.releaseAnswers = false;
        before = MicGuard.before(mute);
        assertEquals(MicGuard.Before.HELD, before.verdict);
        assertEquals(MicGuard.CLOSING_WAIT_MS, mute.now);
    }

    @Test
    public void aSuspendedMicrophoneIsNeverReleased() {
        // 17 December 2026: a recording stuck in the afternoon, the car
        // parked, and in the evening the release that lost the device.
        final Car car = new Car();
        car.micOpenUntil = Long.MAX_VALUE;
        car.micSuspended = true;
        car.releaseClosesAfter = 0;
        final MicGuard.Before before = MicGuard.before(car);
        assertEquals(MicGuard.Before.SUSPENDED, before.verdict);
        assertTrue(before.blocked());
        assertEquals(0, car.releases);
        assertEquals("microphone held: SUSPENDED pid 114", before.describe());
        assertFalse(MicGuard.mayRelease(car.microphone()));
        assertTrue(MicGuard.mayRelease(MicDevice.Pcm.closed()));
        assertTrue(MicGuard.mayRelease(MicDevice.parse(RUNNING)));
        assertTrue(MicGuard.mayRelease(MicDevice.Pcm.unknown()));
    }

    @Test
    public void whereTheDevicesCannotBeReadNothingIsDecided() {
        final Car car = new Car();
        car.readable = false;
        car.micOpenUntil = Long.MAX_VALUE;
        assertEquals(MicGuard.Before.UNKNOWN, MicGuard.before(car).verdict);
        assertFalse(MicGuard.before(car).blocked());
        assertEquals(MicGuard.ON_UNKNOWN, MicGuard.after(car));
        assertTrue(MicGuard.beforeClose(car));
        assertEquals(0, car.now);
    }

    @Test
    public void aRecordingIsCheckedToBeOnTheMicrophone() {
        // On the microphone.
        final Car right = new Car();
        right.micOpensAt = 0;
        assertEquals(MicGuard.ON_MICROPHONE, MicGuard.after(right));
        assertEquals(0, right.now);

        // The driver fell back to the default device: silence, and the voice slows down.
        final Car wrong = new Car();
        wrong.fallbackOpen = true;
        assertEquals(MicGuard.ON_FALLBACK, MicGuard.after(wrong));

        // The microphone shows a moment later.
        final Car late = new Car();
        late.micOpensAt = 60;
        assertEquals(MicGuard.ON_MICROPHONE, MicGuard.after(late));
        assertEquals(75, late.now);

        // Neither ever shows: not known, and not waited for longer than said.
        final Car none = new Car();
        assertEquals(MicGuard.ON_UNKNOWN, MicGuard.after(none));
        assertEquals(MicGuard.VERIFY_WAIT_MS, none.now);

        // Both open: the microphone is this recording's (it was free before).
        final Car both = new Car();
        both.micOpensAt = 0;
        both.fallbackOpen = true;
        assertEquals(MicGuard.ON_MICROPHONE, MicGuard.after(both));
    }

    @Test
    public void aMicrophoneThatSleptIsWokenBeforeItIsClosed() {
        // Awake: closed at once.
        final Car awake = new Car();
        awake.micOpenUntil = Long.MAX_VALUE;
        assertTrue(MicGuard.beforeClose(awake));
        assertEquals(0, awake.now);

        // The head unit slept with the recording open: the next read wakes it.
        final Car slept = new Car();
        slept.micOpenUntil = Long.MAX_VALUE;
        slept.micSuspended = true;
        slept.micWakesAt = 90;
        assertTrue(MicGuard.beforeClose(slept));
        assertEquals(100, slept.now);

        // It never wakes: said, so the application can warn.
        final Car dead = new Car();
        dead.micOpenUntil = Long.MAX_VALUE;
        dead.micSuspended = true;
        assertFalse(MicGuard.beforeClose(dead));
        assertEquals(MicGuard.WAKE_WAIT_MS, dead.now);

        // Closed already.
        assertTrue(MicGuard.beforeClose(new Car()));
    }
}
