package it.smg.hu.manager;

import org.junit.Test;
import static org.junit.Assert.*;

public class UsbPreparationTest {
    private final UsbPreparation preparation = new UsbPreparation();

    @Test public void detachWhileOpeningCannotPublishAfterIdReuse() {
        UsbPreparation.Request first = preparation.begin(61);
        assertTrue(preparation.detach(61));
        UsbPreparation.Request second = preparation.begin(61);
        assertFalse(preparation.current(first));
        assertFalse(preparation.finish(first));
        assertTrue(preparation.current(second));
        assertTrue(preparation.finish(second));
        assertFalse(preparation.busy());
    }

    @Test public void removalOfStorageDoesNotCancelTheBox() {
        UsbPreparation.Request box = preparation.begin(1);
        assertFalse(preparation.detach(2));
        assertTrue(preparation.finish(box));
        assertFalse(preparation.finish(box));
        assertFalse(preparation.detach(1));
    }

    @Test public void manualRecoveryInvalidatesOutstandingResults() {
        UsbPreparation.Request earlier = preparation.begin(1);
        preparation.cancel();
        assertFalse(preparation.busy());
        assertFalse(preparation.finish(earlier));
        assertFalse(preparation.finish(null));
    }

    @Test(expected = IllegalStateException.class)
    public void neverVerifyTwoAccessoriesAtOnce() {
        preparation.begin(1);
        preparation.begin(2);
    }
}
