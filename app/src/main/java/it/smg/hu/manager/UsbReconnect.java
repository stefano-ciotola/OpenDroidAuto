package it.smg.hu.manager;

/** Budget shared across service instances. Times use elapsedRealtime, including sleep. */
final class UsbReconnect {
    static final long WINDOW_MS = 20_000L;
    private static final long QUIET_MS = 60_000L;
    private long lastFailure = -1;
    private int attempts;

    synchronized long delay(long now, String error, int code) {
        boolean transientIo = ("SSL_READ".equals(error) || "SSL_WRITE".equals(error))
                && (code == 2 || code == 3 || code == 5);
        if (!transientIo && !"USB_TRANSFER".equals(error) && !"USB OPEN DEVICE".equals(error)
                && !"SSL_NOT_ACTIVE".equals(error)) return -1;
        if (lastFailure < 0 || now - lastFailure >= QUIET_MS) attempts = 0;
        lastFailure = now;
        if (attempts >= 2) return -1;
        if (++attempts == 2) return 2000L;
        // A stale session can leave the accessory enumerated. The service
        // arms this timer only after stop() has released the old transport.
        return "SSL_NOT_ACTIVE".equals(error) && code == 0 ? 350L : 750L;
    }

    static boolean candidate(int vendor, int product, boolean phone, boolean permission) {
        return permission && (UsbAccessoryIds.isAoap(vendor, product)
                || (vendor == UsbAccessoryIds.GOOGLE_VENDOR_ID && product == 0x4ee1 && phone));
    }
}
