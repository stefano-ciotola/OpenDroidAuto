package it.smg.hu.projection;

import java.nio.ByteBuffer;

/**
 * The microphone's pieces on their way from the recording to Android Auto.
 *
 * The recording thread (AudioInput) puts each piece here as soon as it is
 * captured and never waits for the sending; the session takes all that has
 * gathered at each of its reads, in one message. What may wait here is
 * capped: when the sending stalls, the oldest pieces go, so a stall costs a
 * gap and never a delay that grows and stays (the other side of a call, or
 * Siri, hearing the driver late).
 *
 * Before, the session read one whole AudioRecord minimum buffer at a time and
 * only after the previous one had left over USB, so the recording waited for
 * the sending and what piled up in the recorder was the delay.
 */
final class MicQueue {

    private final byte[][] pieces_;
    private final int[] lengths_;
    private final long[] stamps_;
    private final int pieceBytes_;
    private int head_;
    private int count_;
    private boolean closed_;
    private long dropped_;
    private long lastTakenAt_;

    MicQueue(int pieceBytes, int capacity) {
        if (pieceBytes <= 0 || capacity <= 0) {
            throw new IllegalArgumentException("piece " + pieceBytes + " capacity " + capacity);
        }
        pieceBytes_ = pieceBytes;
        pieces_ = new byte[capacity][pieceBytes];
        lengths_ = new int[capacity];
        stamps_ = new long[capacity];
    }

    int capacity() {
        return pieces_.length;
    }

    /** A piece just recorded, stamped now (ms); when full the oldest goes. */
    synchronized void put(byte[] piece, int length, long now) {
        if (closed_ || length <= 0) {
            return;
        }
        final int capacity = pieces_.length;
        if (count_ == capacity) {
            head_ = (head_ + 1) % capacity;
            count_--;
            dropped_++;
        }
        final int slot = (head_ + count_) % capacity;
        final int n = Math.min(length, pieceBytes_);
        System.arraycopy(piece, 0, pieces_[slot], 0, n);
        lengths_[slot] = n;
        stamps_[slot] = now;
        count_++;
        notifyAll();
    }

    /**
     * Waits up to waitMs for a piece, then copies into out, from its position,
     * as many pieces as fit, oldest first (part of the first one if not even
     * that fits). Returns the bytes copied: 0 when none came in time, -1 once
     * closed with nothing left.
     */
    synchronized int take(ByteBuffer out, long waitMs) throws InterruptedException {
        final long deadline = System.nanoTime() + waitMs * 1_000_000L;
        while (count_ == 0 && !closed_) {
            final long left = deadline - System.nanoTime();
            if (left <= 0) {
                return 0;
            }
            wait(Math.max(1L, left / 1_000_000L));
        }
        if (count_ == 0) {
            return -1;
        }
        lastTakenAt_ = stamps_[head_];
        final int capacity = pieces_.length;
        int total = 0;
        while (count_ > 0 && lengths_[head_] <= out.remaining()) {
            out.put(pieces_[head_], 0, lengths_[head_]);
            total += lengths_[head_];
            head_ = (head_ + 1) % capacity;
            count_--;
        }
        if (total == 0 && out.remaining() > 0) {
            // A buffer smaller than a piece: what fits, the rest stays first in line.
            final int n = out.remaining();
            final byte[] first = pieces_[head_];
            out.put(first, 0, n);
            System.arraycopy(first, n, first, 0, lengths_[head_] - n);
            lengths_[head_] -= n;
            total = n;
        }
        return total;
    }

    /** When the oldest piece of the last take was recorded (the put's now). */
    synchronized long lastTakenAt() {
        return lastTakenAt_;
    }

    /** Pieces dropped so far because the sending fell behind. */
    synchronized long dropped() {
        return dropped_;
    }

    synchronized int queued() {
        return count_;
    }

    /** No more pieces: a waiting take returns what is left, then -1. */
    synchronized void close() {
        closed_ = true;
        notifyAll();
    }
}
