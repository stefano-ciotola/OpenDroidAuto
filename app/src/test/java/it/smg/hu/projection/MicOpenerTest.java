package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class MicOpenerTest {

    /** For the tests with a start that hangs: short, so they do not take long... */
    private static final long OPEN_MS = 300;
    private static final long RELEASE_MS = 300;
    /** ...and for the others long, so a slow machine is not taken for a hang. */
    private static final long PATIENT_MS = 20000;

    /** A microphone that does what each test scripts: one step per opening. */
    private static final class FakeDevice implements MicOpener.Device {
        /** What each opening does: "ok", "hang" (until released), "dead" (never returns), or a failure. */
        private final String[] script_;
        private int opened_;
        final List<String> calls = new ArrayList<>();
        final List<Object> closed = new ArrayList<>();
        /** Whether release() can be asked at all. */
        boolean canRelease = true;
        /** What a hung opening returns once released: a failure, or "ok" for a start that then succeeds. */
        String afterRelease = "state 1";
        /** The opening that hangs now, freed by the next release(). */
        private CountDownLatch hanging_;
        final CountDownLatch dead = new CountDownLatch(1);
        final CountDownLatch orphanClosed = new CountDownLatch(1);

        FakeDevice(String... script) {
            script_ = script;
        }

        @Override
        public MicOpener.Outcome open() {
            final String step;
            synchronized (this) {
                step = script_[Math.min(opened_, script_.length - 1)];
                opened_++;
                calls.add("open");
            }
            if (step.equals("ok")) {
                return MicOpener.Outcome.recording("recorder" + opened_);
            }
            if (step.equals("hang")) {
                final CountDownLatch mine = new CountDownLatch(1);
                synchronized (this) {
                    hanging_ = mine;
                }
                await(mine);
                return afterRelease.equals("ok") ? MicOpener.Outcome.recording("late") : MicOpener.Outcome.failed(afterRelease);
            }
            if (step.equals("dead")) {
                await(dead);
                return MicOpener.Outcome.recording("orphan");
            }
            if (step.equals("throw")) {
                throw new IllegalStateException("boom");
            }
            return MicOpener.Outcome.failed(step);
        }

        private static void await(CountDownLatch latch) {
            try {
                latch.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public synchronized void close(Object recorder) {
            closed.add(recorder);
            orphanClosed.countDown();
        }

        @Override
        public boolean release(int span) {
            synchronized (this) {
                calls.add("release " + span);
            }
            if (!canRelease) {
                return false;
            }
            synchronized (this) {
                if (hanging_ != null) {
                    hanging_.countDown();
                    hanging_ = null;
                }
            }
            return true;
        }

        @Override
        public synchronized void pause(long ms) {
            calls.add("pause " + ms);
        }

        synchronized String log() {
            return calls.toString();
        }
    }

    private static MicOpener.Result open(FakeDevice device) {
        final boolean hangs = java.util.Arrays.asList(device.script_).contains("hang")
                || java.util.Arrays.asList(device.script_).contains("dead");
        return new MicOpener(device, hangs ? OPEN_MS : PATIENT_MS, hangs ? RELEASE_MS : PATIENT_MS).open();
    }

    @Test
    public void aPlainOpening() {
        final FakeDevice device = new FakeDevice("ok");
        final MicOpener.Result result = open(device);
        assertEquals("recorder1", result.recorder);
        assertEquals(1, result.attempts);
        assertEquals(0, result.hangs);
        assertEquals(0, result.releases);
        assertFalse(result.stuck);
        assertEquals("", result.describe());
        assertEquals("[open]", device.log());
    }

    @Test
    public void refusedOnceThenOpen() {
        final FakeDevice device = new FakeDevice("state 1", "ok");
        final MicOpener.Result result = open(device);
        assertEquals("recorder2", result.recorder);
        assertEquals(2, result.attempts);
        assertEquals(0, result.releases);
        assertEquals("2nd try", result.describe());
        // A moment for whoever had it, no release yet.
        assertEquals("[open, pause " + MicOpener.RETRY_PAUSE_MS + ", open]", device.log());
    }

    @Test
    public void refusedTwiceIsAStuckRecordingLeftBehind() {
        final FakeDevice device = new FakeDevice("state 1", "state 1", "ok");
        final MicOpener.Result result = open(device);
        assertEquals("recorder3", result.recorder);
        assertEquals(3, result.attempts);
        assertEquals(0, result.hangs);
        assertEquals(1, result.releases);
        assertEquals("freed a stuck recording, 3rd try", result.describe());
        assertEquals("[open, pause " + MicOpener.RETRY_PAUSE_MS + ", open, release " + MicOpener.WIDE_SPAN
                + ", pause " + MicOpener.SETTLE_MS + ", open]", device.log());
    }

    @Test
    public void refusedEveryTime() {
        final FakeDevice device = new FakeDevice("state 1");
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertEquals("state 1", result.failure);
        assertEquals(MicOpener.MAX_ATTEMPTS, result.attempts);
        assertFalse(result.stuck);
        assertEquals("state 1 x3, release x1", result.describe());
    }

    @Test
    public void wrongSettingsAreNotTriedAgain() {
        final FakeDevice device = new FakeDevice("config", "ok");
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertEquals(1, result.attempts);
        assertEquals("config", result.describe());
        assertEquals("[open]", device.log());
    }

    @Test
    public void anOpeningThatThrowsIsAFailure() {
        final FakeDevice device = new FakeDevice("throw", "ok");
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertEquals("IllegalStateException", result.failure);
        assertEquals(1, result.attempts);
    }

    @Test
    public void aHungStartIsFreedAndTriedAgain() {
        final FakeDevice device = new FakeDevice("hang", "ok");
        final long before = System.nanoTime();
        final MicOpener.Result result = open(device);
        final long tookMs = (System.nanoTime() - before) / 1000000L;
        assertEquals("recorder2", result.recorder);
        assertEquals(2, result.attempts);
        assertEquals(1, result.hangs);
        assertEquals(1, result.releases);
        assertFalse(result.stuck);
        assertEquals("hung, freed, 2nd try", result.describe());
        assertEquals("[open, release " + MicOpener.NEAR_SPAN + ", pause " + MicOpener.SETTLE_MS + ", open]", device.log());
        assertTrue("waited for the hang: " + tookMs, tookMs >= OPEN_MS - 20);
    }

    @Test
    public void aStartThatSaysRecordingAfterTheReleaseIsNotBelieved() {
        // Android 4.0 answers "started" to a start it gave up: that recorder is dead.
        final FakeDevice device = new FakeDevice("hang", "ok");
        device.afterRelease = "ok";
        final MicOpener.Result result = open(device);
        assertEquals("recorder2", result.recorder);
        assertEquals(2, result.attempts);
        assertEquals(1, result.hangs);
        assertEquals("hung, freed, 2nd try", result.describe());
        synchronized (device) {
            assertEquals(1, device.closed.size());
            assertEquals("late", device.closed.get(0));
        }
        assertEquals("[open, release " + MicOpener.NEAR_SPAN + ", pause " + MicOpener.SETTLE_MS + ", open]", device.log());
    }

    @Test
    public void aStartThatHangsEveryTimeEndsAsAFailure() {
        final FakeDevice device = new FakeDevice("hang");
        device.afterRelease = "ok";
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertFalse(result.stuck);
        assertEquals("hung", result.failure);
        assertEquals(3, result.attempts);
        assertEquals(3, result.hangs);
        assertEquals(3, result.releases);
        assertEquals("hung x3, release x3", result.describe());
        synchronized (device) {
            assertEquals(3, device.closed.size());
        }
    }

    @Test
    public void aStartThatNeverComesBackIsStuck() throws Exception {
        final FakeDevice device = new FakeDevice("dead", "ok");
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertTrue(result.stuck);
        assertEquals(1, result.attempts);
        assertEquals(1, result.hangs);
        assertEquals(1, result.releases);
        assertEquals("STUCK in the Honda's sound server", result.describe());
        // Nothing more is opened on top of it.
        assertEquals("[open, release " + MicOpener.NEAR_SPAN + "]", device.log());

        // Should it ever come back, nobody is waiting: it closes what it opened.
        device.dead.countDown();
        assertTrue(device.orphanClosed.await(5, TimeUnit.SECONDS));
        synchronized (device) {
            assertEquals(1, device.closed.size());
            assertEquals("orphan", device.closed.get(0));
        }
    }

    @Test
    public void aHangWithNoWayToReleaseIsStuckAtOnce() {
        final FakeDevice device = new FakeDevice("hang", "ok");
        device.canRelease = false;
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertTrue(result.stuck);
        assertEquals(0, result.releases);
        assertEquals("[open, release " + MicOpener.NEAR_SPAN + "]", device.log());
        device.canRelease = true;
        device.release(1); // lets the fake thread end
    }

    @Test
    public void aHangOnTheLastTryIsAFailureNotAStuckMicrophone() {
        // Refused twice, then a hang that the release frees: the server is not blocked any more.
        final FakeDevice device = new FakeDevice("state 1", "init", "hang");
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertFalse(result.stuck);
        assertEquals(3, result.attempts);
        assertEquals(1, result.hangs);
        assertEquals(2, result.releases);
        assertEquals("state 1 x3, hung x1, release x2", result.describe());
    }

    @Test
    public void whichFailuresAreWorthAnotherTry() {
        assertTrue(MicOpener.worthRetrying("state 1"));
        assertTrue(MicOpener.worthRetrying("init"));
        assertTrue(MicOpener.worthRetrying("start"));
        assertTrue(MicOpener.worthRetrying("hung"));
        assertFalse(MicOpener.worthRetrying("config"));
        assertFalse(MicOpener.worthRetrying("min buffer -2 at 16000"));
        assertFalse(MicOpener.worthRetrying("stuck"));
    }

    @Test
    public void theRecorderBufferIsEightSecondsWithinALimit() {
        // The Honda's microphone: 16 kHz mono, 16 bit, minimum buffer 8192 bytes.
        assertEquals(256000, MicOpener.recordBufferBytes(8192, 16000, 1, 2));
        // Both channels, or recorded at 48 kHz: the limit, in whole frames.
        assertEquals(262144, MicOpener.recordBufferBytes(8192, 16000, 2, 2));
        assertEquals(262144, MicOpener.recordBufferBytes(16384, 48000, 2, 2));
        assertEquals(262143, MicOpener.recordBufferBytes(8192, 48000, 3, 1));
        assertEquals(0, MicOpener.recordBufferBytes(16384, 48000, 2, 2) % 4);
        // Never under what it had before, four minimum buffers.
        assertEquals(400000, MicOpener.recordBufferBytes(100000, 48000, 2, 2));
        // A slow, narrow recording gets its eight seconds and no more.
        assertEquals(64000, MicOpener.recordBufferBytes(1024, 8000, 1, 1));
    }

    @Test
    public void theRecorderIsHandedOverAsItIs() {
        final Object recorder = new Object();
        final MicOpener.Result result = new MicOpener(new MicOpener.Device() {
            @Override
            public MicOpener.Outcome open() {
                return MicOpener.Outcome.recording(recorder);
            }

            @Override
            public void close(Object unused) {
            }

            @Override
            public boolean release(int span) {
                return false;
            }

            @Override
            public void pause(long ms) {
            }
        }).open();
        assertSame(recorder, result.recorder);
        assertNotNull(result.failure);
    }
}
