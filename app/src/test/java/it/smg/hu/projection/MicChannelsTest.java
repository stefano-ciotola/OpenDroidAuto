package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MicChannelsTest {

    private static byte[] stereo(int... samples) {
        final byte[] b = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            b[2 * i] = (byte) samples[i];
            b[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        return b;
    }

    private static int sample(byte[] b, int index) {
        return (short) ((b[2 * index] & 0xff) | (b[2 * index + 1] << 8));
    }

    @Test
    public void bothIsTheAverageAndEachSideIsItself() {
        final byte[] in = stereo(1000, 3000, -32768, -32768, 32767, -32768, 7, -8);
        final byte[] out = new byte[8];
        assertEquals(8, MicChannels.toMono(in, in.length, MicChannels.BOTH, out));
        assertEquals(2000, sample(out, 0));
        assertEquals(-32768, sample(out, 1));
        assertEquals(-1, sample(out, 2));
        assertEquals(-1, sample(out, 3));

        MicChannels.toMono(in, in.length, MicChannels.LEFT, out);
        assertEquals(1000, sample(out, 0));
        assertEquals(32767, sample(out, 2));
        MicChannels.toMono(in, in.length, MicChannels.RIGHT, out);
        assertEquals(3000, sample(out, 0));
        assertEquals(-32768, sample(out, 2));
    }

    @Test
    public void theKernelsGrantReadsAsRateChannelsAndBlock() {
        final String params = "access: RW_INTERLEAVED\nformat: S16_LE\nsubformat: STD\nchannels: 2\n"
                + "rate: 16000 (16000/1)\nperiod_size: 256\nbuffer_size: 1024\n";
        assertEquals("16000 Hz 2 ch, period 256 (16 ms), buffer 1024", MicChannels.describeHwParams(params));
        assertEquals("16000 Hz 2 ch, period 2048 (128 ms), buffer 8192",
                MicChannels.describeHwParams(params.replace("256", "2048").replace("1024", "8192")));
    }

    @Test
    public void aClosedOrMissingPcmSaysNothing() {
        assertEquals("", MicChannels.describeHwParams("closed\n"));
        assertEquals("", MicChannels.describeHwParams(null));
        assertEquals("", MicChannels.describeHwParams("  "));
        assertEquals(-1, MicChannels.number("rate: x\n", "rate:"));
        assertEquals(-1, MicChannels.number("channels: 2\n", "rate:"));
    }
}
