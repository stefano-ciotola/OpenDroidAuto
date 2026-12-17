package it.smg.hu.manager;

import static org.junit.Assert.assertEquals;

import org.junit.Before;
import org.junit.Test;

public class StartTimelineTest {

    private final StartTimeline timeline = StartTimeline.app();

    @Before
    public void setUp() {
        timeline.resetForTest();
    }

    @Test
    public void nothingBeforeAStart() {
        assertEquals("start: -", timeline.report());
        timeline.mark(StartTimeline.DECODER, 100);
        timeline.state("IDLE", 200);
        assertEquals("start: -", timeline.report());
    }

    @Test
    public void aStartFromTheBoxToTheFirstFrame() {
        timeline.state("AOAP_SWITCHING", 10000);
        assertEquals("start: aoap 0 s", timeline.report());
        timeline.state("CONNECTING", 10420);
        timeline.state("ACTIVE", 12140);
        timeline.mark(StartTimeline.DECODER, 12290);
        assertEquals("start: aoap 0 > connecting +0.4 > active +2.1 > decoder +2.3 s", timeline.report());
        timeline.mark(StartTimeline.FRAME, 12940);
        assertEquals("start: aoap 0 > connecting +0.4 > active +2.1 > decoder +2.3 > frame +2.9 s", timeline.report());
    }

    @Test
    public void whatComesAfterTheFirstFrameChangesNothing() {
        timeline.state("CONNECTING", 0);
        timeline.state("ACTIVE", 1000);
        timeline.mark(StartTimeline.DECODER, 1200);
        timeline.mark(StartTimeline.FRAME, 1500);
        // The picture goes away and comes back (another screen of the head
        // unit): the decoder starts again, frames keep arriving.
        timeline.mark(StartTimeline.DECODER, 60000);
        timeline.mark(StartTimeline.FRAME, 60100);
        timeline.state("ACTIVE", 61000);
        assertEquals("start: connecting 0 > active +1.0 > decoder +1.2 > frame +1.5 s", timeline.report());
    }

    @Test
    public void aStepSeenTwiceCountsTheFirstTime() {
        timeline.state("CONNECTING", 0);
        timeline.state("CONNECTING", 700);
        timeline.state("ACTIVE", 2000);
        assertEquals("start: connecting 0 > active +2.0 s", timeline.report());
    }

    @Test
    public void theNextSessionIsANewStart() {
        timeline.state("CONNECTING", 0);
        timeline.state("ACTIVE", 1000);
        timeline.mark(StartTimeline.FRAME, 1500);
        timeline.state("DISCONNECTING", 500000);
        timeline.state("IDLE", 500100);
        // The last start stays to be read until the next one begins.
        assertEquals("start: connecting 0 > active +1.0 > frame +1.5 s", timeline.report());
        timeline.state("PERMISSION_PENDING", 600000);
        timeline.state("CONNECTING", 603200);
        assertEquals("start: permission 0 > connecting +3.2 s", timeline.report());
    }

    @Test
    public void aStartThatFailsSaysWhereItStopped() {
        timeline.state("AOAP_SWITCHING", 0);
        timeline.state("CONNECTING", 400);
        timeline.state("ERROR", 5400);
        assertEquals("start: aoap 0 > connecting +0.4 s (stopped: error)", timeline.report());
        // A decoder step outside a start is not one.
        timeline.mark(StartTimeline.DECODER, 6000);
        assertEquals("start: aoap 0 > connecting +0.4 s (stopped: error)", timeline.report());
    }
}
