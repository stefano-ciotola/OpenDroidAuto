package it.smg.hu.projection;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class MicQueueTest {

    private static byte[] piece(int size, int value) {
        final byte[] p = new byte[size];
        java.util.Arrays.fill(p, (byte) value);
        return p;
    }

    private static byte[] taken(ByteBuffer out) {
        final byte[] b = new byte[out.position()];
        final ByteBuffer view = out.duplicate();
        view.flip();
        view.get(b);
        return b;
    }

    @Test
    public void allThatGatheredLeavesInOneTakeOldestFirst() throws Exception {
        final MicQueue queue = new MicQueue(4, 8);
        queue.put(piece(4, 1), 4, 100);
        queue.put(piece(4, 2), 4, 120);
        queue.put(piece(4, 3), 4, 140);
        final ByteBuffer out = ByteBuffer.allocate(64);
        assertEquals(12, queue.take(out, 0));
        assertArrayEquals(new byte[]{1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3}, taken(out));
        assertEquals(100, queue.lastTakenAt());
        assertEquals(0, queue.queued());
    }

    @Test
    public void onlyWholePiecesThatFit() throws Exception {
        final MicQueue queue = new MicQueue(4, 8);
        queue.put(piece(4, 1), 4, 0);
        queue.put(piece(4, 2), 4, 20);
        final ByteBuffer out = ByteBuffer.allocate(6);
        assertEquals(4, queue.take(out, 0));
        assertEquals(1, queue.queued());
        final ByteBuffer next = ByteBuffer.allocate(6);
        assertEquals(4, queue.take(next, 0));
        assertEquals(20, queue.lastTakenAt());
    }

    @Test
    public void aBufferSmallerThanAPieceGetsItInParts() throws Exception {
        final MicQueue queue = new MicQueue(4, 2);
        queue.put(new byte[]{1, 2, 3, 4}, 4, 0);
        final ByteBuffer out = ByteBuffer.allocate(3);
        assertEquals(3, queue.take(out, 0));
        assertArrayEquals(new byte[]{1, 2, 3}, taken(out));
        final ByteBuffer rest = ByteBuffer.allocate(3);
        assertEquals(1, queue.take(rest, 0));
        assertArrayEquals(new byte[]{4}, taken(rest));
    }

    @Test
    public void whenTheSendingFallsBehindTheOldestGoAndTheDelayStaysCapped() throws Exception {
        final MicQueue queue = new MicQueue(2, 3);
        for (int i = 1; i <= 7; i++) {
            queue.put(piece(2, i), 2, i * 20);
        }
        assertEquals(4, queue.dropped());
        assertEquals(3, queue.queued());
        final ByteBuffer out = ByteBuffer.allocate(16);
        assertEquals(6, queue.take(out, 0));
        assertArrayEquals(new byte[]{5, 5, 6, 6, 7, 7}, taken(out));
        assertEquals(100, queue.lastTakenAt()); // the oldest kept, not the first recorded
    }

    @Test
    public void aTakeWaitsForTheNextPieceAndNoLonger() throws Exception {
        final MicQueue queue = new MicQueue(2, 4);
        final long start = System.nanoTime();
        assertEquals(0, queue.take(ByteBuffer.allocate(8), 50));
        assertTrue(System.nanoTime() - start >= 45_000_000L);

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicInteger got = new AtomicInteger();
        final Thread reader = new Thread(() -> {
            try {
                got.set(queue.take(ByteBuffer.allocate(8), 5000));
            } catch (InterruptedException ignored) {
            }
            done.countDown();
        });
        reader.start();
        Thread.sleep(30);
        queue.put(piece(2, 9), 2, 0);
        assertTrue(done.await(1, TimeUnit.SECONDS));
        assertEquals(2, got.get());
    }

    @Test
    public void closingWakesAWaitingTakeAndEndsTheQueue() throws Exception {
        final MicQueue queue = new MicQueue(2, 4);
        queue.put(piece(2, 1), 2, 0);
        queue.close();
        queue.put(piece(2, 2), 2, 0); // ignored once closed
        assertEquals(2, queue.take(ByteBuffer.allocate(8), 0)); // what was left
        assertEquals(-1, queue.take(ByteBuffer.allocate(8), 1000));

        final MicQueue open = new MicQueue(2, 4);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicInteger got = new AtomicInteger(99);
        new Thread(() -> {
            try {
                got.set(open.take(ByteBuffer.allocate(8), 5000));
            } catch (InterruptedException ignored) {
            }
            done.countDown();
        }).start();
        Thread.sleep(30);
        open.close();
        assertTrue(done.await(1, TimeUnit.SECONDS));
        assertEquals(-1, got.get());
    }
}
