package it.smg.hu.manager;

import org.junit.Test;
import static org.junit.Assert.*;

public class UsbScanGateTest {
    @Test public void burstKeepsLatestWakeAndOneDashboardRefresh() {
        UsbScanGate gate = new UsbScanGate();
        StringBuilder trace = new StringBuilder();
        assertTrue(gate.begin(false, () -> fail()));
        for (int i = 0; i < 20; i++) {
            assertFalse(gate.begin(false, () -> trace.append("dashboard")));
            assertFalse(gate.begin(true, () -> fail()));
        }
        assertFalse(gate.begin(true, () -> trace.append("wake")));
        gate.finish();
        assertEquals("wakedashboard", trace.toString());
        assertTrue(gate.begin(true, () -> fail()));
        gate.finish();
        assertEquals("wakedashboard", trace.toString());
    }

    @Test public void staleDeviceSnapshotCanBeRejectedEvenIfUsbIdRepeats() {
        UsbScanGate gate = new UsbScanGate();
        assertTrue(gate.begin(true, () -> fail()));
        int before = gate.revision();
        gate.devicesChanged();
        assertTrue(before != gate.revision());
        gate.finish();
        assertTrue(gate.begin(false, () -> fail()));
    }
}
