package it.smg.hu.manager;

import org.junit.Test;

import static org.junit.Assert.*;

public class VoiceRecoveryTest {
    private final VoiceRecovery gate = new VoiceRecovery();

    @Test public void onlyOnceForHintAndVoiceUntilBackground() {
        assertEquals(-1, gate.ticket());
        gate.visible(true);
        int hint = gate.ticket();
        assertTrue(gate.claim(hint, 1000, true, false, 197, 96, 197));
        gate.visible(true);
        assertEquals(-1, gate.ticket());
        assertFalse(gate.claim(hint, 20, true, false, 197, 96, 197));
        gate.visible(false);
        gate.visible(true);
        assertTrue(gate.claim(gate.ticket(), 0, true, false, 197, 196, 197));
    }

    @Test public void oldHintsCannotSwitchSources() {
        gate.visible(true);
        int previous = gate.ticket();
        gate.visible(false);
        assertFalse(gate.claim(previous, 20, true, false, 197, 96, 197));
        gate.visible(true);
        assertFalse(gate.claim(previous, 20, true, false, 197, 96, 197));
        assertFalse(gate.claim(gate.ticket(), 1001, true, false, 197, 96, 197));
        assertFalse(gate.claim(gate.ticket(), -1, true, false, 197, 96, 197));
    }

    @Test public void leavesOtherScreensAndSourcesAlone() {
        gate.visible(true);
        int hint = gate.ticket();
        for (int screen : new int[]{-1, 0, 87, 92, 96, 133, 198, 255}) {
            assertFalse(gate.claim(hint, 10, true, false, screen, 96, 197));
        }
        for (int audio : new int[]{-1, 0, 87, 92, 133, 197, 198, 255}) {
            assertFalse(gate.claim(hint, 10, true, false, 197, audio, 197));
        }
        assertFalse(gate.claim(hint, 10, true, false, 197, 96, 120));
        assertFalse(gate.claim(hint, 10, true, false, 96, 96, 96));
        assertEquals(hint, gate.ticket());
    }

    @Test public void blockedOrAlreadyFocusedDoesNotConsumeTheOpportunity() {
        gate.visible(true);
        int hint = gate.ticket();
        assertFalse(gate.claim(hint, 30, true, true, 197, 96, 197));
        assertFalse(gate.claim(hint, 30, false, false, 197, 96, 197));
        assertTrue(gate.claim(hint, 30, true, false, 197, 96, 197));
    }
}
