package it.smg.hu.projection;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.IdentityHashMap;

import org.junit.Test;
import static org.junit.Assert.*;

public class PcmPlaybackTest {
    @Test public void packetCopyPreservesDirectViewAndPlayerOwnership() {
        PcmPool pool = new PcmPool();
        ByteBuffer source = ByteBuffer.allocateDirect(6);
        source.put(new byte[]{1, 2, 3, 4, 5, 6});
        source.position(1);
        source.limit(5);
        byte[] first = pool.copy(source);
        source.put(1, (byte) 9);
        byte[] second = pool.copy(source);
        assertArrayEquals(new byte[]{2, 3, 4, 5}, first);
        assertArrayEquals(new byte[]{9, 3, 4, 5}, second);
        assertEquals(1, source.position());
        assertEquals(5, source.limit());
        pool.release(first);
        assertSame(first, pool.copy(source));
        assertEquals(9, first[0]);
        pool.release(second);
        assertEquals(2, pool.copy(ByteBuffer.allocate(2)).length);
    }

    @Test public void longStreamReusesPacketsAfterQueueFills() {
        PcmPool pool = new PcmPool();
        ByteBuffer input = ByteBuffer.allocate(8192);
        byte[][] pending = new byte[32][];
        IdentityHashMap<byte[], Boolean> seen = new IdentityHashMap<>();
        for (int i = 0; i < 42031; i++) {
            input.putInt(0, i);
            byte[] packet = pool.copy(input);
            seen.put(packet, true);
            assertTrue(seen.size() <= 33);
            int slot = i % pending.length;
            if (i >= pending.length) {
                assertEquals(i - pending.length, ByteBuffer.wrap(pending[slot]).getInt());
                pool.release(pending[slot]);
            }
            pending[slot] = packet;
        }
        assertEquals(33, seen.size());
    }

    @Test public void cacheHasFiniteCapacityAndIgnoresOversizePackets() {
        PcmPool pool = new PcmPool();
        ByteBuffer input = ByteBuffer.allocate(8192);
        IdentityHashMap<byte[], Boolean> cached = new IdentityHashMap<>();
        for (int i = 0; i < 32; ++i) cached.put(pool.copy(input), true);
        for (byte[] packet : cached.keySet()) pool.release(packet);
        int reused = 0;
        for (int i = 0; i < 32; ++i) if (cached.containsKey(pool.copy(input))) reused++;
        assertEquals(8, reused);
        ByteBuffer large = ByteBuffer.allocate(65536);
        byte[] packet = pool.copy(large);
        pool.release(packet);
        assertNotSame(packet, pool.copy(large));
    }

    private static class Sink extends PcmWriter {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final int[] returns;
        int calls;
        int stopAfter = Integer.MAX_VALUE;
        Sink(int... returns) { this.returns = returns; }
        @Override boolean active() { return calls < stopAfter; }
        @Override int write(byte[] data, int offset, int length) {
            assertEquals(data.length - offset, length);
            int n = returns[calls++];
            if (n > 0) bytes.write(data, offset, n);
            return n;
        }
    }

    @Test public void shortWritesDoNotDuplicateOrLoseBytes() {
        Sink sink = new Sink(1, 0, 3, 2, 2, 8);
        byte[] data = {7, 6, 5, 4, 3, 2, 1, 0};
        assertEquals(8, sink.writeFully(data));
        assertArrayEquals(data, sink.bytes.toByteArray());
        assertEquals(8, sink.writeFully(new byte[8]));
        assertEquals(8, sink.accepted);
    }

    @Test public void permanentStallIsBoundedAndNextPacketCanPlay() {
        Sink sink = new Sink(2, 0, 0, 0, 0, 6);
        assertEquals(0, sink.writeFully(new byte[6]));
        assertEquals(2, sink.accepted);
        assertEquals(6, sink.writeFully(new byte[6]));
    }

    @Test public void stopOrErrorKeepsOnlyAcceptedPrefix() {
        Sink sink = new Sink(4, -3);
        assertEquals(-3, sink.writeFully(new byte[8]));
        assertEquals(4, sink.accepted);
        sink = new Sink(2, 6);
        sink.stopAfter = 1;
        assertEquals(0, sink.writeFully(new byte[8]));
        assertEquals(2, sink.accepted);
        assertEquals(1, sink.calls);
    }
}
