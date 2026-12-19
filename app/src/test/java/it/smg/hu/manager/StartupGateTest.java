package it.smg.hu.manager;

import org.junit.Test;

import static it.smg.hu.manager.StartupGate.*;
import static org.junit.Assert.*;

public class StartupGateTest {
    @Test public void resumeNeedsBothServicesAndNoOutstandingAudioRepair() {
        assertTrue(canProbe(state(0,0,0,0,0,false,true,true), 9500, false));
        assertFalse(canProbe(State.READY, 9500, true));
        assertFalse(canProbe(state(0,0,0,0,0,false,true,false), 9500, false));
        assertFalse(canProbe(state(0,0,0,0,0,false,false,true), 9500, false));
        assertFalse(canProbe(State.UNKNOWN, 9500, false));
        assertTrue(canProbe(State.RESUMING, AutoStart.BOOT_SETTLE_MS, false));
    }

    @Test public void timeAloneNeverPreemptsAnOccupiedHondaScreen() {
        for (State busy : new State[] {
                state(1,0,0,0,0,false,true,true),
                state(0,1,0,0,0,false,true,true),
                state(0,2,0,0,0,false,true,true),
                state(0,0,1,0,0,false,true,true),
                state(0,0,0,2,0,false,true,true),
                state(0,0,0,0,92,false,true,true),
                state(0,0,0,0,198,false,true,true),
                state(0,0,0,0,0,true,true,true)}) {
            assertFalse(canProbe(busy, 500_000, false));
        }
    }
}
