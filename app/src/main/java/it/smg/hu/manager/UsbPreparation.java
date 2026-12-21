package it.smg.hu.manager;

/** One asynchronous accessory check at a time. Called under USBManager's device lock. */
final class UsbPreparation {
    static final class Request {
        final int deviceId;
        private Request(int id) { deviceId = id; }
    }

    private Request pending;

    boolean busy() { return pending != null; }

    Request begin(int deviceId) {
        if (busy()) throw new IllegalStateException("Accessory verification already running");
        pending = new Request(deviceId);
        return pending;
    }

    boolean current(Request request) { return pending != null && pending == request; }

    boolean finish(Request request) {
        if (!current(request)) return false;
        pending = null;
        return true;
    }

    boolean detach(int deviceId) {
        return busy() && pending.deviceId == deviceId && finish(pending);
    }

    void cancel() { pending = null; }
}
