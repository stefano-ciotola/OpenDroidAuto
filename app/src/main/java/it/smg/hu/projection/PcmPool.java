package it.smg.hu.projection;

import java.nio.ByteBuffer;

/** Free packets only. Queue and player have exclusive ownership until release. */
final class PcmPool {
    private static final int MAX_BYTES = 16 * 1024;
    private final byte[][] free = new byte[8][];
    private int count;

    byte[] copy(ByteBuffer source) {
        final int start = source.position();
        byte[] data = acquire(source.remaining());
        try {
            source.get(data);
            return data;
        } finally {
            source.position(start);
        }
    }

    private synchronized byte[] acquire(int size) {
        for (int i = count - 1; i >= 0; --i) {
            if (free[i].length != size) continue;
            byte[] data = free[i];
            free[i] = free[--count];
            free[count] = null;
            return data;
        }
        return new byte[size];
    }

    synchronized void release(byte[] data) {
        if (data == null || data.length > MAX_BYTES) return;
        // Adapt to a format change even if all slots held a different size.
        if (count == free.length) free[0] = data;
        else free[count++] = data;
    }
}
