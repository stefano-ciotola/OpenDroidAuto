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
    /** ...and for the others long, so a slow machine is not taken for a hang. */
    private static final long PATIENT_MS = 20000;

    /** A microphone that does what each test scripts: one step per opening. */
    private static class FakeDevice implements MicOpener.Device {
        /** What each opening does: "ok", "dead" (does not return until the test lets it), "throw", or a failure. */
        private final String[] script_;
        private int opened_;
        final List<String> calls = new ArrayList<>();
        final List<Object> closed = new ArrayList<>();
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
            if (step.equals("dead")) {
                try {
                    dead.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return MicOpener.Outcome.recording("orphan");
            }
            if (step.equals("throw")) {
                throw new IllegalStateException("boom");
            }
            return MicOpener.Outcome.failed(step);
        }

        @Override
        public synchronized void close(Object recorder) {
            closed.add(recorder);
            orphanClosed.countDown();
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
        final boolean hangs = java.util.Arrays.asList(device.script_).contains("dead");
        return new MicOpener(device, hangs ? OPEN_MS : PATIENT_MS).open();
    }

    @Test
    public void aPlainOpening() {
        final FakeDevice device = new FakeDevice("ok");
        final MicOpener.Result result = open(device);
        assertEquals("recorder1", result.recorder);
        assertEquals(1, result.attempts);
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
        assertEquals("2nd try", result.describe());
        // A moment for whoever had it, and that is all.
        assertEquals("[open, pause " + MicOpener.RETRY_PAUSE_MS + ", open]", device.log());
    }

    @Test
    public void refusedTwiceIsGivenUp() {
        final FakeDevice device = new FakeDevice("state 1", "state 1", "ok");
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertEquals("state 1", result.failure);
        assertEquals(2, result.attempts);
        assertFalse(result.stuck);
        assertEquals("state 1 x2", result.describe());
        // No third try, and nothing asked of the sound server.
        assertEquals("[open, pause " + MicOpener.RETRY_PAUSE_MS + ", open]", device.log());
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
    public void aStartThatDoesNotComeBackIsGivenUpAndNothingElseIsTried() throws Exception {
        final FakeDevice device = new FakeDevice("dead", "ok");
        final long before = System.nanoTime();
        final MicOpener.Result result = open(device);
        final long tookMs = (System.nanoTime() - before) / 1000000L;
        assertNull(result.recorder);
        assertTrue(result.stuck);
        assertEquals("stuck", result.failure);
        assertEquals(1, result.attempts);
        assertEquals("open timeout", result.describe());
        assertTrue("waited for it: " + tookMs, tookMs >= OPEN_MS - 20);
        // Nothing is opened on top of it, and nothing is asked of the sound server.
        assertEquals("[open]", device.log());

        // Should it ever come back, nobody is waiting: it closes what it opened.
        device.dead.countDown();
        assertTrue(device.orphanClosed.await(5, TimeUnit.SECONDS));
        synchronized (device) {
            assertEquals(1, device.closed.size());
            assertEquals("orphan", device.closed.get(0));
        }
    }

    @Test
    public void aHangOnTheSecondTryIsStuckToo() {
        final FakeDevice device = new FakeDevice("state 1", "dead");
        final MicOpener.Result result = open(device);
        assertNull(result.recorder);
        assertTrue(result.stuck);
        assertEquals(2, result.attempts);
        assertEquals("[open, pause " + MicOpener.RETRY_PAUSE_MS + ", open]", device.log());
        device.dead.countDown();
    }

    @Test
    public void whichFailuresAreWorthAnotherTry() {
        assertTrue(MicOpener.worthRetrying("state 1"));
        assertTrue(MicOpener.worthRetrying("init"));
        assertTrue(MicOpener.worthRetrying("start"));
        assertFalse(MicOpener.worthRetrying("config"));
        assertFalse(MicOpener.worthRetrying("min buffer -2 at 16000"));
        assertFalse(MicOpener.worthRetrying("stuck"));
    }

    @Test
    public void usesTheLegacyCaptureBuffer() {
        assertEquals(32768, MicOpener.recordBufferBytes(8192));
    }

    private static class Honda extends FakeDevice {
        String mode = "ecnc ok";
        boolean cancelled;
        Honda(String... script) { super(script); }
        @Override public String prepare() { calls.add("voice"); return mode; }
        @Override public void finish() { calls.add("end"); }
        @Override public boolean cancelled() { return cancelled; }
    }

    @Test
    public void voiceSettlesBeforeCaptureAndStaysThroughRetries() {
        final Honda device = new Honda("state 1", "ok");
        final MicOpener opener = new MicOpener(device);
        assertNotNull(opener.open().recorder);
        assertEquals("[voice, pause 300, open, pause 450, open]", device.log());
        opener.finish();
        opener.finish();
        assertEquals("[voice, pause 300, open, pause 450, open, end]", device.log());
    }

    @Test
    public void aReturnedVoiceRefusalStillAllowsOrdinaryCapture() {
        final Honda device = new Honda("ok");
        device.mode = "ecnc failed ret -1";
        final MicOpener opener = new MicOpener(device);
        assertNotNull(opener.open().recorder);
        opener.finish();
        assertEquals("[voice, pause 300, open, end]", device.log());
    }

    @Test
    public void noCaptureDuringVoiceTimeoutOrAfterStop() {
        final Honda device = new Honda("ok");
        device.mode = "ecnc timeout";
        assertEquals("ecnc timeout", open(device).failure);
        assertEquals("[voice, end]", device.log());
        device.mode = "ecnc ok";
        device.cancelled = true;
        assertNull(open(device).recorder);
        assertEquals("[voice, end, voice, pause 300, end]", device.log());
    }

    @Test
    public void timedOutTestKeepsTheInputUntilItsLateRecorderIsClosed() throws Exception {
        final MicOpener.Slot slot = new MicOpener.Slot();
        final FakeDevice test = new FakeDevice("dead");
        final Honda phone = new Honda("ok");
        final MicOpener next = new MicOpener(phone, slot, PATIENT_MS);
        assertTrue(new MicOpener(test, slot, OPEN_MS).open().stuck);
        assertTrue(slot.pending());
        assertNull(next.open().recorder);
        assertEquals("[]", phone.log());
        test.dead.countDown();
        assertTrue(test.orphanClosed.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 500 && slot.pending(); i++) Thread.sleep(5);
        assertFalse(slot.pending());
        assertNotNull(next.open().recorder);
        assertNull(new MicOpener(test, slot, OPEN_MS).open().recorder);
        next.finish();
        assertEquals("[open]", test.log());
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
            public void pause(long ms) {
            }
        }).open();
        assertSame(recorder, result.recorder);
        assertNotNull(result.failure);
    }
}
