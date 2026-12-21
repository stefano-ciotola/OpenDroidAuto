package it.smg.hu.projection;

import org.junit.Test;
import static org.junit.Assert.*;

public class TouchPointsTest {
    @Test public void exactHondaPixelsWithoutRoundTripDrift() {
        TouchPoints points = new TouchPoints(800, 480, 800, 480);
        int[] storage = points.data;
        for (int x = 0; x < 800; x++) {
            points.set(0, x, x % 480, 7);
            assertEquals(x, storage[0]);
            assertEquals(x % 480, storage[1]);
            assertEquals(7, storage[2]);
        }
        assertSame(storage, points.data);
    }

    @Test public void scaledPinchPreservesOrderAndPointerId() {
        TouchPoints points = new TouchPoints(800, 480, 1280, 720);
        assertTrue(points.accepts(2, 1));
        points.set(0, 400, 240, 13);
        points.set(1, 200, 120, 2);
        assertArrayEquals(new int[]{640,360,13,320,180,2},
                java.util.Arrays.copyOf(points.data, 6));
        points.set(0, 200, 120, 2);
        assertEquals(2, points.data[2]);
    }

    @Test public void outsideReleaseIsClampedAtTheEdge() {
        TouchPoints points = new TouchPoints(800, 480, 800, 480);
        points.set(0, -0.5f, 480, 1);
        assertEquals(0, points.data[0]);
        assertEquals(479, points.data[1]);
        points.set(0, 825, -130, 1);
        assertEquals(799, points.data[0]);
        assertEquals(0, points.data[1]);
    }

    @Test public void invalidGeometryOrPointerIndexIsRejected() {
        TouchPoints points = new TouchPoints(800, 480, 800, 480);
        assertFalse(points.accepts(-1, 0));
        assertFalse(points.accepts(1, 1));
        assertFalse(points.accepts(2, -1));
        assertFalse(points.accepts(33, 0));
        assertTrue(points.accepts(32, 31));
        assertFalse(new TouchPoints(0, 0, 800, 480).accepts(1, 0));
    }
}
