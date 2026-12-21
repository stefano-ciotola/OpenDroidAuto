package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AudioProbeTest {

    @Test
    public void theFirstQuestionWaitsForTheApplicationToBeUp() {
        // The head unit woke up long ago: nothing to settle, only the application's own start.
        assertEquals(AudioProbe.AFTER_APP_START_MS, AudioProbe.firstQuestionDelayMs(0));
        assertEquals(AudioProbe.AFTER_APP_START_MS, AudioProbe.firstQuestionDelayMs(-5));
        // Nearly settled: still not before the application is up.
        assertEquals(AudioProbe.AFTER_APP_START_MS, AudioProbe.firstQuestionDelayMs(20_000));
    }

    @Test
    public void onAHeadUnitJustStartedItIsAskedALittleBeforeAStartMayGo() {
        // Started 70 s ago, 50 s left of the 120: asked 35 s from now, 15 s before a waiting start goes.
        assertEquals(35_000, AudioProbe.firstQuestionDelayMs(50_000));
        assertEquals(105_000, AudioProbe.firstQuestionDelayMs(120_000));
    }

    @Test public void theReplyMustComeFromThisWakeCycle() {
        org.junit.Assert.assertTrue(AudioProbe.freshAnswer(400, 402));
        org.junit.Assert.assertFalse(AudioProbe.freshAnswer(400, 5400));
        org.junit.Assert.assertFalse(AudioProbe.freshAnswer(400, 399));
    }
}
