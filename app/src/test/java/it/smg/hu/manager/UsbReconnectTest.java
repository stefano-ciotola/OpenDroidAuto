package it.smg.hu.manager;

import org.junit.Test;

import static org.junit.Assert.*;

public class UsbReconnectTest {
    @Test public void boundRetriesEvenIfErrorChangesBetweenSessions() {
        UsbReconnect retry = new UsbReconnect();
        assertEquals(750, retry.delay(0, "SSL_WRITE", 2));
        assertEquals(2000, retry.delay(8000, "USB_TRANSFER", 5));
        assertEquals(-1, retry.delay(15000, "USB OPEN DEVICE", -1));
        assertEquals(-1, retry.delay(64000, "SSL_NOT_ACTIVE", 0));
        assertEquals(750, retry.delay(124000, "SSL_READ", 5));
    }

    @Test public void fastRetryOnlyForFirstStaleSessionAfterQuietPeriod() {
        UsbReconnect retry = new UsbReconnect();
        assertEquals(350, retry.delay(0, "SSL_NOT_ACTIVE", 0));
        assertEquals(2000, retry.delay(500, "SSL_NOT_ACTIVE", 0));
        assertEquals(-1, retry.delay(3000, "SSL_NOT_ACTIVE", 0));
        assertEquals(750, retry.delay(63000, "SSL_NOT_ACTIVE", 5));
        assertEquals(350, retry.delay(123000, "SSL_NOT_ACTIVE", 0));
    }

    @Test public void skipUnknownAndPersistentFailures() {
        UsbReconnect retry = new UsbReconnect();
        assertEquals(-1, retry.delay(0, "SSL_HANDSHAKE", 2));
        assertEquals(-1, retry.delay(0, "SSL_READ_CERTIFICATE", 5));
        assertEquals(-1, retry.delay(0, "SSL_WRITE", 1));
        assertEquals(-1, retry.delay(0, null, 2));
        assertEquals(-1, retry.delay(0, "USB GENERIC ERROR", -1));
        assertEquals(750, retry.delay(0, "USB OPEN DEVICE", -1));
    }

    @Test public void passiveScanRequiresKnownIdsAndExistingPermission() {
        assertTrue(UsbReconnect.candidate(6353, 20193, true, true));
        assertTrue(UsbReconnect.candidate(6353, 11520, true, true));
        assertFalse(UsbReconnect.candidate(6353, 11520, true, false));
        assertFalse(UsbReconnect.candidate(6353, 20193, false, true));
        assertFalse(UsbReconnect.candidate(6353, 20193, true, false));
        assertFalse(UsbReconnect.candidate(0x04e8, 20193, true, true));
    }
}
