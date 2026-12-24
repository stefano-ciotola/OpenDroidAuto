package it.smg.hu.projection;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import it.smg.libs.common.SpeexEcho;

public class EchoCancellerTest {

    private static final int PIECE = 320; // AudioInput's 20 ms at 16 kHz
    private static final long MS = 1000000L;

    private static final class FakeClock implements EchoCanceller.Clock {
        long nanos = 5000 * MS;

        @Override
        public long nanos() {
            return nanos;
        }
    }

    /** Remembers what it was given; "cancels" by taking the reference off the microphone. */
    private static final class FakeEngine implements EchoCanceller.Engine {
        final FakeClock clock;
        final List<short[]> refs = new ArrayList<>();
        final int[] stats = new int[SpeexEcho.STATS];
        long handle = 7;
        int noiseDb = -1;
        int hint = -1;
        int created;
        int destroyed;
        boolean accepts = true;
        RuntimeException failure;
        long busyNanos;

        FakeEngine(FakeClock clock) {
            this.clock = clock;
            stats[SpeexEcho.STAT_DELAY_MS] = -1;
        }

        @Override
        public long create(int noiseSuppressDb) {
            created++;
            noiseDb = noiseSuppressDb;
            return handle;
        }

        @Override
        public void destroy(long h) {
            destroyed++;
        }

        @Override
        public void hint(long h, int delayMs) {
            hint = delayMs;
        }

        @Override
        public boolean process(long h, byte[] mic, short[] ref, int samples) {
            if (failure != null) {
                throw failure;
            }
            clock.nanos += busyNanos;
            final short[] copy = new short[samples];
            System.arraycopy(ref, 0, copy, 0, samples);
            refs.add(copy);
            if (!accepts) {
                return false;
            }
            for (int i = 0; i < samples; i++) {
                final int value = (short) ((mic[2 * i] & 0xff) | (mic[2 * i + 1] << 8)) - ref[i];
                mic[2 * i] = (byte) value;
                mic[2 * i + 1] = (byte) (value >> 8);
            }
            return true;
        }

        @Override
        public void stats(long h, int[] out) {
            System.arraycopy(stats, 0, out, 0, Math.min(out.length, stats.length));
        }

        /** The reference handed over so far, piece after piece, as one array. */
        short[] reference() {
            int total = 0;
            for (short[] ref : refs) {
                total += ref.length;
            }
            final short[] all = new short[total];
            int at = 0;
            for (short[] ref : refs) {
                System.arraycopy(ref, 0, all, at, ref.length);
                at += ref.length;
            }
            return all;
        }
    }

    private static final class FakeStore implements EchoCanceller.DelayStore {
        int delay = -1;
        int saves;

        @Override
        public int delayMs() {
            return delay;
        }

        @Override
        public void delayMs(int delayMs) {
            delay = delayMs;
            saves++;
        }
    }

    private FakeClock clock;
    private FakeEngine engine;
    private FakeStore store;
    private EchoCanceller canceller;

    @Before
    public void setUp() {
        MicStats.resetForTest();
        clock = new FakeClock();
        engine = new FakeEngine(clock);
        store = new FakeStore();
        canceller = new EchoCanceller(clock);
    }

    private EchoCanceller.Session open() {
        final EchoCanceller.Session session = canceller.open(engine, store, 16000, 1, 16);
        assertNotNull(canceller.refusal(), session);
        return session;
    }

    private static byte[] pcm(int samples, int value) {
        final byte[] bytes = new byte[2 * samples];
        for (int i = 0; i < samples; i++) {
            bytes[2 * i] = (byte) value;
            bytes[2 * i + 1] = (byte) (value >> 8);
        }
        return bytes;
    }

    private static byte[] stereo(int frames, int left, int right) {
        final byte[] bytes = new byte[4 * frames];
        for (int i = 0; i < frames; i++) {
            bytes[4 * i] = (byte) left;
            bytes[4 * i + 1] = (byte) (left >> 8);
            bytes[4 * i + 2] = (byte) right;
            bytes[4 * i + 3] = (byte) (right >> 8);
        }
        return bytes;
    }

    /** The microphone reads a piece every 20 ms, {@code count} times, the first one 20 ms from now. */
    private void pieces(EchoCanceller.Session session, int count) {
        for (int i = 0; i < count; i++) {
            clock.nanos += 20 * MS;
            session.process(new byte[2 * PIECE], 2 * PIECE);
        }
    }

    /** Where in the reference handed over a sound written {@code ms} after the first piece's start shows. */
    private static int place(int ms) {
        return ms * 16 + EchoCanceller.LAG;
    }

    private static void assertSound(short[] reference, int from, int to, int value) {
        for (int i = 0; i < reference.length; i++) {
            assertEquals("sample " + i, i >= from && i < to ? value : 0, reference[i]);
        }
    }

    @Test
    public void shortWriteUsesStartTimeAndOnlyAcceptedPrefix() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        long start = tap.writeStart();
        pieces(session, 1);
        tap.accepted(pcm(PIECE, 900), PIECE, 1f, true, start);
        pieces(session, 4);
        assertSound(engine.reference(), place(100), place(100) + PIECE / 2, 900);
    }

    @Test
    public void completedWriteFromPreviousCallDoesNotEnterNewReference() {
        final EchoCanceller.Session first = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        long start = tap.writeStart();
        first.close();
        clock.nanos += 100 * MS;
        final EchoCanceller.Session second = open();
        tap.accepted(pcm(PIECE, 900), 2 * PIECE, 1f, true, start);
        pieces(second, 5);
        assertSound(engine.reference(), 0, 0, 0);
    }

    @Test
    public void whatIsPlayedShowsWhereItWasWritten() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5); // 100 ms
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        pieces(session, 5);
        // Written 100 ms in: the microphone finds it there, read LAG later.
        assertSound(engine.reference(), place(100), place(100) + PIECE, 1000);
        assertEquals(10, engine.refs.size());
    }

    @Test
    public void soundAfterSoundStaysInOnePieceWhenTheThreadIsLate() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        // The next packet 27 ms later instead of 20, the track still playing
        // the first: it plays right after it all the same.
        clock.nanos += 27 * MS;
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, false);
        clock.nanos -= 27 * MS;
        pieces(session, 6);
        assertSound(engine.reference(), place(100), place(100) + 2 * PIECE, 1000);
    }

    @Test
    public void aTrackThatRanEmptyStartsAgainAtTheClock() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        pieces(session, 5); // 200 ms: the track has played it all
        tap.played(pcm(PIECE, 2000), 2 * PIECE, 1f, true);
        pieces(session, 5);
        final short[] reference = engine.reference();
        assertEquals(1000, reference[place(100)]);
        assertEquals(0, reference[place(100) + PIECE]);
        assertEquals(0, reference[place(200) - 1]);
        assertEquals(2000, reference[place(200)]);
        assertEquals(2000, reference[place(200) + PIECE - 1]);
        assertEquals(0, reference[place(200) + PIECE]);
    }

    @Test
    public void anEmptyTrackNeverPutsSoundBeforeWhatItAlreadyWrote() {
        // A burst: two packets at once into an empty track. The second one
        // follows the first, it does not land on top of it.
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        pieces(session, 6);
        assertSound(engine.reference(), place(100), place(100) + 2 * PIECE, 1000);
    }

    @Test
    public void silenceMovesThePlaceOn() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        // 40 ms of lead-in, then the sound, written in one go.
        tap.silence(2 * 2 * PIECE, true);
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, false);
        pieces(session, 8);
        assertSound(engine.reference(), place(140), place(140) + PIECE, 1000);
    }

    @Test
    public void fortyEightKilohertzStereoComesDownToSixteenMono() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(48000, 2, 16);
        assertNotNull(tap);
        pieces(session, 5);
        // 40 ms: left 3000, right 1000, their average 2000.
        tap.played(stereo(1920, 3000, 1000), 4 * 1920, 1f, true);
        pieces(session, 6);
        final short[] reference = engine.reference();
        assertEquals(0, reference[place(100) - 1]);
        // Past the filter's first millisecond, the level is the average's.
        for (int i = place(100) + 32; i < place(100) + 2 * PIECE - 1; i++) {
            assertTrue("sample " + i + " is " + reference[i], Math.abs(reference[i] - 2000) <= 2);
        }
        assertEquals(0, reference[place(100) + 2 * PIECE + 1]);
    }

    @Test
    public void twoPlaybacksAddUpAndTheSumIsClipped() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap music = canceller.tap(16000, 1, 16);
        final EchoCanceller.Tap voice = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        music.played(pcm(PIECE, 20000), 2 * PIECE, 1f, true);
        voice.played(pcm(PIECE / 2, 20000), PIECE, 1f, true);
        pieces(session, 5);
        final short[] reference = engine.reference();
        assertEquals(Short.MAX_VALUE, reference[place(100)]);
        assertEquals(Short.MAX_VALUE, reference[place(100) + PIECE / 2 - 1]);
        assertEquals(20000, reference[place(100) + PIECE / 2]);
    }

    @Test
    public void theTracksVolumeScalesWhatIsAdded() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        tap.played(pcm(PIECE, -8000), 2 * PIECE, 0.25f, true);
        pieces(session, 5);
        assertSound(engine.reference(), place(100), place(100) + PIECE, -2000);
    }

    @Test
    public void theEngineChangesTheMicrophoneInPlace() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 1);
        tap.played(pcm(4 * PIECE, 300), 8 * PIECE, 1f, true);
        pieces(session, 3);
        clock.nanos += 20 * MS;
        final byte[] piece = pcm(PIECE, 1000);
        session.process(piece, piece.length);
        // The fake engine takes the reference (300 by now) off the microphone.
        assertArrayEquals(pcm(PIECE, 700), piece);
    }

    @Test
    public void nothingIsTakenWhileTheMicrophoneIsClosed() {
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        assertFalse(tap.listening());
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        final EchoCanceller.Session session = open();
        assertTrue(tap.listening());
        pieces(session, 5);
        assertSound(engine.reference(), 0, 0, 0);
        session.close();
        assertFalse(tap.listening());
        assertEquals(1, engine.destroyed);
        session.close();
        assertEquals(1, engine.destroyed);
    }

    @Test
    public void aTapFindsItsPlaceAgainInTheNextCall() {
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        EchoCanceller.Session session = open();
        pieces(session, 2);
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        pieces(session, 2);
        session.close();
        clock.nanos += 60000 * MS;
        engine.refs.clear();
        session = open();
        pieces(session, 5);
        // The track is still playing something from before: no matter, this
        // opening's first write goes where the clock is.
        tap.played(pcm(PIECE, 500), 2 * PIECE, 1f, false);
        pieces(session, 5);
        assertSound(engine.reference(), place(100), place(100) + PIECE, 500);
    }

    @Test
    public void formatsItDoesNotTake() {
        assertNull(canceller.tap(44100, 2, 16));
        assertNull(canceller.tap(16000, 1, 8));
        assertNull(canceller.tap(48000, 6, 16));
        assertNotNull(canceller.tap(48000, 1, 16));
        assertNotNull(canceller.tap(16000, 2, 16));

        assertNull(canceller.open(engine, store, 48000, 1, 16));
        assertEquals("48000 Hz 1 ch 16 bit", canceller.refusal());
        assertNull(canceller.open(engine, store, 16000, 2, 16));
        assertNull(canceller.open(null, store, 16000, 1, 16));
        assertTrue(canceller.refusal(), canceller.refusal().startsWith("no library"));
        engine.handle = 0;
        assertNull(canceller.open(engine, store, 16000, 1, 16));
        assertEquals("no memory", canceller.refusal());
        assertFalse(canceller.tap(16000, 1, 16).listening());
    }

    @Test
    public void lastCallsDelayGoesInAndTheNewOneIsKept() {
        store.delay = 380;
        final EchoCanceller.Session session = open();
        assertEquals(380, engine.hint);
        assertEquals(EchoCanceller.NOISE_SUPPRESS_DB, engine.noiseDb);
        assertEquals("aec delay 380 ms (last call's) | echo -0 dB | match 0% | ref ? | cpu 0%", session.describe());
        engine.stats[SpeexEcho.STAT_DELAY_MS] = 384;
        engine.stats[SpeexEcho.STAT_LOCKED] = 1;
        engine.stats[SpeexEcho.STAT_ERLE_DB] = 16;
        engine.stats[SpeexEcho.STAT_SCORE_PCT] = 42;
        pieces(session, EchoCanceller.WINDOW);
        assertEquals("aec delay 384 ms | echo -16 dB | match 42% | ref silent | cpu 0%", session.describe());
        assertTrue(MicStats.report(), MicStats.report().contains("\nmic-aec delay 384 ms | echo -16 dB"));
        session.close();
        assertEquals(384, store.delay);
        assertEquals(1, store.saves);
    }

    @Test
    public void aDelayNeverFoundIsNotKept() {
        store.delay = 380;
        final EchoCanceller.Session session = open();
        engine.stats[SpeexEcho.STAT_DELAY_MS] = 120; // a guess the engine never confirmed
        pieces(session, EchoCanceller.WINDOW);
        assertEquals("aec delay 120 ms (?) | echo -0 dB | match 0% | ref silent | cpu 0%", session.describe());
        session.close();
        assertEquals(380, store.delay);
        assertEquals(0, store.saves);
    }

    @Test
    public void aLostDelayIsReportedButDoesNotSeedTheNextCall() {
        final EchoCanceller.Session session = open();
        assertEquals(-1, engine.hint);
        assertEquals("aec searching | echo -0 dB | match 0% | ref ? | cpu 0%", session.describe());
        engine.stats[SpeexEcho.STAT_DELAY_MS] = 200;
        engine.stats[SpeexEcho.STAT_LOCKED] = 1;
        pieces(session, EchoCanceller.WINDOW);
        engine.stats[SpeexEcho.STAT_LOCKED] = 0;
        engine.stats[SpeexEcho.STAT_RELOCKS] = 2;
        pieces(session, EchoCanceller.WINDOW);
        assertEquals("aec delay 200 ms (lost) | echo -0 dB | match 0% | ref silent | cpu 0% | moved x2", session.describe());
        session.close();
        assertEquals(-1, store.delay);
        assertEquals(0, store.saves);
    }

    @Test
    public void anEngineThatThrowsIsLeftOutAndTheMicrophoneGoesOn() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 2);
        engine.failure = new IllegalStateException("boom");
        clock.nanos += 20 * MS;
        final byte[] piece = pcm(PIECE, 1234);
        session.process(piece, piece.length);
        assertArrayEquals(pcm(PIECE, 1234), piece);
        assertFalse(session.active());
        assertFalse(tap.listening());
        assertEquals("aec OFF: failed IllegalStateException", session.describe());
        assertTrue(MicStats.report(), MicStats.report().contains("\nmic-aec OFF: failed IllegalStateException"));
        // From here on it is not even asked.
        engine.failure = null;
        final int asked = engine.refs.size();
        pieces(session, 3);
        assertEquals(asked, engine.refs.size());
        session.close();
        assertEquals(1, engine.destroyed);
        assertEquals(0, store.saves);
    }

    @Test
    public void anEngineThatKeepsRefusingIsLeftOut() {
        final EchoCanceller.Session session = open();
        engine.accepts = false;
        pieces(session, EchoCanceller.MAX_REFUSALS - 1);
        assertTrue(session.active());
        pieces(session, 1);
        assertFalse(session.active());
        assertEquals("aec OFF: refused", session.describe());
    }

    @Test
    public void aProcessorThatCannotKeepUpTurnsItOff() {
        final EchoCanceller.Session session = open();
        engine.busyNanos = 15 * MS; // 15 ms of work for 20 ms of sound
        for (int i = 0; i < EchoCanceller.SLOW_WINDOWS * EchoCanceller.WINDOW - 1; i++) {
            clock.nanos += 5 * MS;
            session.process(new byte[2 * PIECE], 2 * PIECE);
        }
        assertTrue(session.active());
        clock.nanos += 5 * MS;
        session.process(new byte[2 * PIECE], 2 * PIECE);
        assertFalse(session.active());
        assertEquals("aec OFF: too slow, 75% of a core", session.describe());
    }

    @Test
    public void aBusyMomentAloneDoesNotTurnItOff() {
        final EchoCanceller.Session session = open();
        engine.busyNanos = 15 * MS;
        for (int i = 0; i < 2 * EchoCanceller.WINDOW; i++) {
            clock.nanos += 5 * MS;
            session.process(new byte[2 * PIECE], 2 * PIECE);
        }
        engine.busyNanos = MS;
        for (int i = 0; i < 4 * EchoCanceller.WINDOW; i++) {
            clock.nanos += 19 * MS;
            session.process(new byte[2 * PIECE], 2 * PIECE);
        }
        assertTrue(session.active());
        assertTrue(session.describe(), session.describe().contains("| cpu 5%"));
    }

    @Test
    public void lostMicrophoneSamplesMoveItsPlace() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, EchoCanceller.WINDOW);
        // 200 ms of the microphone never arrive (its buffer overran): from
        // here on every piece is 200 ms later than the count says.
        clock.nanos += 200 * MS;
        // Noticed once a whole stretch of pieces, even its freshest, was late.
        pieces(session, 2 * EchoCanceller.WINDOW);
        assertTrue(session.describe(), session.describe().endsWith("| resync x1"));
        // Sound written now is found where the clock says again.
        final int before = engine.reference().length;
        tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
        pieces(session, 5);
        final short[] reference = engine.reference();
        assertEquals(0, reference[before + EchoCanceller.LAG - 1]);
        assertEquals(1000, reference[before + EchoCanceller.LAG]);
        // And it does not happen again.
        pieces(session, 3 * EchoCanceller.WINDOW);
        assertTrue(session.describe(), session.describe().endsWith("| resync x1"));
    }

    @Test
    public void piecesThatComeInBurstsAreNotLostSamples() {
        // The thread stalls 100 ms, then reads the five pieces that gathered
        // one after the other: nothing was lost, nothing moves.
        final EchoCanceller.Session session = open();
        pieces(session, EchoCanceller.WINDOW);
        for (int round = 0; round < 10; round++) {
            clock.nanos += 100 * MS;
            for (int i = 0; i < 5; i++) {
                session.process(new byte[2 * PIECE], 2 * PIECE);
            }
        }
        pieces(session, EchoCanceller.WINDOW);
        assertFalse(session.describe(), session.describe().contains("resync"));
    }

    @Test
    public void theFreshestOfTheFirstPiecesSetsTheMicrophonesPlace() {
        // The Honda hands the microphone over in blocks (here 128 ms): the
        // thread reads six or seven pieces in a row, the first of them long
        // after it ended. The place on the timeline must go by the freshest.
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        final long opened = clock.nanos;
        final int block = 2048;
        int captured = 0;
        int read = 0;
        boolean written = false;
        for (int j = 1; j <= 40; j++) {
            final long blockAt = opened + (long) j * block * 1000000000L / 16000;
            if (!written && blockAt > opened + 3000 * MS) {
                // A sound written exactly 3 s after the opening.
                clock.nanos = opened + 3000 * MS;
                tap.played(pcm(PIECE, 1000), 2 * PIECE, 1f, true);
                written = true;
            }
            clock.nanos = blockAt;
            captured += block;
            while (captured - read >= PIECE) {
                session.process(new byte[2 * PIECE], 2 * PIECE);
                read += PIECE;
            }
        }
        final short[] reference = engine.reference();
        int first = -1;
        for (int i = 0; i < reference.length && first < 0; i++) {
            if (reference[i] != 0) {
                first = i;
            }
        }
        // Microphone sample m was captured m / 16 ms after the opening; the
        // sound written at 3 s belongs LAG after that one, within the 8 ms
        // by which the freshest of the first pieces was itself old.
        assertTrue("found at " + first + ", " + place(3000) + " expected", Math.abs(first - place(3000)) <= 160);
        assertFalse(session.describe(), session.describe().contains("resync"));
    }

    @Test
    public void soundThatMissesTheTimelineIsCounted() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        // Three seconds in one go: more than the timeline holds.
        tap.played(pcm(48000, 100), 96000, 1f, true);
        pieces(session, EchoCanceller.WINDOW);
        final String text = session.describe();
        assertTrue(text, text.contains("| ref late 0 ms over "));
        assertTrue(session.active());
    }

    @Test
    public void piecesThatAreNotWholeFrames() {
        final EchoCanceller.Session session = open();
        final EchoCanceller.Tap tap = canceller.tap(16000, 1, 16);
        pieces(session, 5);
        tap.played(pcm(2 * PIECE, 1000), 4 * PIECE, 1f, true);
        // 25 ms: two frames go to the engine, the half frame after them is
        // skipped on both sides.
        clock.nanos += 25 * MS;
        final byte[] odd = pcm(400, 5000);
        session.process(odd, odd.length);
        assertEquals(320, engine.refs.get(engine.refs.size() - 1).length);
        assertEquals((byte) (5000 & 0xff), odd[2 * 399]);
        assertEquals((byte) (5000 >> 8), odd[2 * 399 + 1]);
        // Less than a frame: left alone.
        final byte[] tiny = pcm(100, 5000);
        final int asked = engine.refs.size();
        session.process(tiny, tiny.length);
        assertEquals(asked, engine.refs.size());
        assertArrayEquals(pcm(100, 5000), tiny);
        assertTrue(session.active());
    }

    @Test
    public void openingAgainClosesTheSessionBefore() {
        final EchoCanceller.Session first = open();
        final EchoCanceller.Session second = open();
        assertEquals(2, engine.created);
        assertEquals(1, engine.destroyed);
        // The first one is done: it leaves the second one's listening alone.
        first.close();
        assertTrue(canceller.tap(16000, 1, 16).listening());
        second.close();
        assertEquals(2, engine.destroyed);
        assertFalse(canceller.tap(16000, 1, 16).listening());
    }
}
