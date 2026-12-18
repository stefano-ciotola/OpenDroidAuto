package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AudioGateTest {

    private static final class FakeClock implements AudioGate.Clock {
        long now = 1000;

        @Override
        public long nowMs() {
            return now;
        }
    }

    @Test
    public void callsThatComeBackNeverCloseTheGate() {
        final FakeClock clock = new FakeClock();
        final AudioGate gate = new AudioGate(clock);
        assertFalse(gate.stuck());
        final Object call = gate.enter("speech open");
        assertEquals(1, gate.waiting());
        clock.now += 150;
        assertFalse(gate.stuck());
        gate.leave(call);
        assertEquals(0, gate.waiting());
        clock.now += 60000;
        assertFalse(gate.stuck());
        assertEquals("", gate.describe());
    }

    @Test
    public void aCallThatStaysOutClosesItAndItsReturnOpensIt() {
        final FakeClock clock = new FakeClock();
        final AudioGate gate = new AudioGate(clock);
        final Object call = gate.enter("speech open");
        clock.now += AudioGate.STUCK_MS - 1;
        assertFalse(gate.stuck());
        clock.now += 1;
        assertTrue(gate.stuck());
        clock.now += 8000;
        assertTrue(gate.stuck());
        assertEquals("speech open, out for 12 s", gate.describe());
        gate.leave(call);
        assertFalse(gate.stuck());
        assertEquals("", gate.describe());
    }

    @Test
    public void aSlowCallBesideAStuckOneDoesNotOpenIt() {
        final FakeClock clock = new FakeClock();
        final AudioGate gate = new AudioGate(clock);
        final Object stuck = gate.enter("media open");
        clock.now += 10000;
        final Object quick = gate.enter("probe");
        assertTrue(gate.stuck());
        assertEquals("media open, out for 10 s (2 calls waiting)", gate.describe());
        gate.leave(quick);
        assertTrue(gate.stuck());
        gate.leave(stuck);
        assertFalse(gate.stuck());
    }

    @Test
    public void theDriverIsToldOncePerSpell() {
        final FakeClock clock = new FakeClock();
        final AudioGate gate = new AudioGate(clock);
        assertFalse(gate.tellOnce());
        final Object first = gate.enter("speech open");
        assertFalse(gate.tellOnce());
        clock.now += AudioGate.STUCK_MS;
        assertTrue(gate.tellOnce());
        assertFalse(gate.tellOnce());
        clock.now += 30000;
        assertFalse(gate.tellOnce());
        // It came back, and later another one hangs: told again.
        gate.leave(first);
        final Object second = gate.enter("media open");
        clock.now += AudioGate.STUCK_MS;
        assertTrue(gate.tellOnce());
        assertFalse(gate.tellOnce());
        gate.leave(second);
    }

    @Test
    public void leavingTwiceOrWithSomethingElseDoesNothing() {
        final FakeClock clock = new FakeClock();
        final AudioGate gate = new AudioGate(clock);
        final Object call = gate.enter("x");
        gate.leave(call);
        gate.leave(call);
        gate.leave(new Object());
        gate.leave(null);
        assertEquals(0, gate.waiting());
        final Object other = gate.enter(null);
        assertEquals(1, gate.waiting());
        clock.now += AudioGate.STUCK_MS;
        assertEquals(", out for 4 s", gate.describe());
        gate.leave(other);
    }
}
