package it.smg.hu.manager;

/** Main looper. Keep one USB enumeration in flight and one follow-up per policy. */
final class UsbScanGate {
    private boolean running;
    private Runnable wake;
    private Runnable dashboard;
    private int revision;

    boolean begin(boolean automatic, Runnable followUp) {
        if (!running) {
            running = true;
            return true;
        }
        if (automatic) wake = followUp;
        else dashboard = followUp;
        return false;
    }

    int revision() { return revision; }

    void devicesChanged() { revision++; }

    void finish() {
        running = false;
        Runnable nextWake = wake;
        Runnable nextDashboard = dashboard;
        wake = dashboard = null;
        if (nextWake != null) nextWake.run();
        if (nextDashboard != null) nextDashboard.run();
    }
}
