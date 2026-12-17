package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class StreamUseTest {

    private static final int VOICE = 15;
    private static final int MUSIC = 11;

    @Test
    public void aStreamNeverUsedHasAlwaysBeenQuiet() {
        final StreamUse use = new StreamUse();
        assertEquals(0, use.open(VOICE));
        assertEquals(StreamUse.ALWAYS, use.quietFor(VOICE, 5000));
        assertEquals(0, use.waitFor(VOICE, 2000, 5000));
    }

    @Test
    public void whileATrackIsOpenNobodyKnowsHowLongToWait() {
        final StreamUse use = new StreamUse();
        use.opened(VOICE);
        assertEquals(1, use.open(VOICE));
        assertEquals(0, use.quietFor(VOICE, 5000));
        assertEquals(-1, use.waitFor(VOICE, 2000, 5000));
        // The music's track says nothing about the voice's channel.
        assertEquals(0, use.open(MUSIC));
        assertEquals(0, use.waitFor(MUSIC, 2000, 5000));
    }

    @Test
    public void quietCountsFromTheLastTrackClosed() {
        final StreamUse use = new StreamUse();
        use.opened(VOICE);
        use.opened(VOICE);
        use.closed(VOICE, 10000);
        // One still open (a voice held after its phrase).
        assertEquals(-1, use.waitFor(VOICE, 2000, 10500));
        use.closed(VOICE, 12000);
        assertEquals(0, use.open(VOICE));
        assertEquals(500, use.quietFor(VOICE, 12500));
        assertEquals(1500, use.waitFor(VOICE, 2000, 12500));
        assertEquals(0, use.waitFor(VOICE, 2000, 14000));
        assertEquals(0, use.waitFor(VOICE, 2000, 20000));
        // A new track: not quiet again.
        use.opened(VOICE);
        assertEquals(-1, use.waitFor(VOICE, 2000, 20000));
    }

    @Test
    public void whatIsNotAStreamIsNotCounted() {
        final StreamUse use = new StreamUse();
        use.opened(-1);
        use.opened(StreamUse.STREAMS);
        use.closed(-1, 100);
        use.closed(StreamUse.STREAMS, 100);
        assertEquals(0, use.open(-1));
        assertEquals(0, use.open(StreamUse.STREAMS));
        assertEquals(StreamUse.ALWAYS, use.quietFor(StreamUse.STREAMS, 100));
        assertEquals(0, use.waitFor(-1, 2000, 100));
    }

    @Test
    public void aCloseWithoutItsOpenDoesNotGoBelowNothing() {
        final StreamUse use = new StreamUse();
        use.closed(VOICE, 1000);
        assertEquals(0, use.open(VOICE));
        use.opened(VOICE);
        assertEquals(1, use.open(VOICE));
        assertEquals(-1, use.waitFor(VOICE, 2000, 1500));
    }

    @Test
    public void aCloseAtTimeZeroStillCountsAsAClose() {
        final StreamUse use = new StreamUse();
        use.opened(VOICE);
        use.closed(VOICE, 0);
        assertEquals(1999, use.waitFor(VOICE, 2000, 2));
    }
}
