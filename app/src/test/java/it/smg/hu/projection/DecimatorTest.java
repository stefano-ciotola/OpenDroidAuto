package it.smg.hu.projection;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DecimatorTest {

    private static byte[] tone(int frames, int channels, double frequency, double rate, int amplitude) {
        final byte[] b = new byte[frames * channels * 2];
        for (int f = 0; f < frames; f++) {
            final int v = (int) Math.round(amplitude * Math.sin(2 * Math.PI * frequency * f / rate));
            for (int c = 0; c < channels; c++) {
                final int at = (f * channels + c) * 2;
                b[at] = (byte) v;
                b[at + 1] = (byte) (v >> 8);
            }
        }
        return b;
    }

    private static int sample(byte[] b, int index) {
        return (short) ((b[2 * index] & 0xff) | (b[2 * index + 1] << 8));
    }

    /** Peak of the output after the filter has filled up. */
    private static int peakAfterSettling(byte[] out, int length, int channels) {
        int peak = 0;
        for (int i = Decimator.TAPS * channels; i < length / 2; i++) {
            peak = Math.max(peak, Math.abs(sample(out, i)));
        }
        return peak;
    }

    @Test
    public void theTapsAddUpToOne() {
        int sum = 0;
        for (int t : Decimator.lowPass(Decimator.TAPS, 0.15)) {
            sum += t;
        }
        assertEquals(1 << 15, sum);
    }

    @Test
    public void aThirdOfTheFramesComeOutAndASteadyLevelStays() {
        final Decimator d = new Decimator(3, 1);
        final byte[] in = new byte[960 * 2];
        for (int i = 0; i < 960; i++) {
            in[2 * i] = (byte) 1000;
            in[2 * i + 1] = (byte) (1000 >> 8);
        }
        final byte[] out = new byte[in.length];
        assertEquals(320 * 2, d.process(in, in.length, out));
        assertEquals(1000, sample(out, 319));
    }

    @Test
    public void speechPassesAndWhatWouldFoldBackDoesNot() {
        // 1 kHz, well inside 16 kHz's band, keeps its level; 20 kHz, which
        // would fold into the band without the filter, is gone.
        final byte[] out = new byte[48000 * 2];
        final Decimator voice = new Decimator(3, 1);
        final int voiceBytes = voice.process(tone(48000, 1, 1000, 48000, 10000), 48000 * 2, out);
        final int voicePeak = peakAfterSettling(out, voiceBytes, 1);
        assertTrue("1 kHz kept: " + voicePeak, voicePeak > 9500 && voicePeak < 10500);

        final Decimator high = new Decimator(3, 1);
        final int highBytes = high.process(tone(48000, 1, 20000, 48000, 10000), 48000 * 2, out);
        final int highPeak = peakAfterSettling(out, highBytes, 1);
        assertTrue("20 kHz removed: " + highPeak, highPeak < 300);
    }

    @Test
    public void piecesJoinExactlyAsOneRun() {
        final byte[] in = tone(48 * 200, 1, 1234, 48000, 12000);
        final byte[] whole = new byte[in.length];
        final int wholeBytes = new Decimator(3, 1).process(in, in.length, whole);

        final Decimator pieces = new Decimator(3, 1);
        final byte[] joined = new byte[in.length];
        int at = 0;
        final int[] sizes = {1920, 2, 58, 1920, 640, 4000};
        int offset = 0;
        for (int i = 0; offset < in.length; i++) {
            final int size = Math.min(sizes[i % sizes.length], in.length - offset);
            final byte[] piece = new byte[size];
            System.arraycopy(in, offset, piece, 0, size);
            final byte[] out = new byte[size + 6];
            final int n = pieces.process(piece, size, out);
            System.arraycopy(out, 0, joined, at, n);
            at += n;
            offset += size;
        }
        assertEquals(wholeBytes, at);
        final byte[] a = new byte[wholeBytes];
        final byte[] b = new byte[wholeBytes];
        System.arraycopy(whole, 0, a, 0, wholeBytes);
        System.arraycopy(joined, 0, b, 0, wholeBytes);
        assertArrayEquals(a, b);
    }

    @Test
    public void stereoChannelsStayApart() {
        final int frames = 4800;
        final byte[] in = new byte[frames * 4];
        for (int f = 0; f < frames; f++) {
            final int left = 3000;
            final int right = -7000;
            in[4 * f] = (byte) left;
            in[4 * f + 1] = (byte) (left >> 8);
            in[4 * f + 2] = (byte) right;
            in[4 * f + 3] = (byte) (right >> 8);
        }
        final byte[] out = new byte[in.length];
        final int n = new Decimator(3, 2).process(in, in.length, out);
        assertEquals(frames / 3 * 4, n);
        final int last = n / 4 - 1;
        assertEquals(3000, sample(out, 2 * last));
        assertEquals(-7000, sample(out, 2 * last + 1));
    }

    @Test
    public void factorOneIsJustTheFilterAtFullRate() {
        final Decimator d = new Decimator(1, 1);
        final byte[] in = tone(1600, 1, 440, 16000, 8000);
        final byte[] out = new byte[in.length];
        assertEquals(in.length, d.process(in, in.length, out));
    }
}
