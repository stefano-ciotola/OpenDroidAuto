package it.smg.hu.projection;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/**
 * A call in the car, played through the app's own EchoCanceller and the real
 * speexdsp engine on a PC: the two threads (playback, microphone), their
 * jitter, an AudioTrack that only starts once its buffer has filled and that
 * plays sooner after it ran empty. Not part of the app (it is not in a
 * source set): a tool, next to honda_sim.py, for trying the canceller without
 * the car. Nothing in it was measured in the car.
 *
 * Build and run: tools/aec/call_sim.sh RUN_DIR [SCENARIO]
 * RUN_DIR: made by honda_sim.py (ref.raw, near.raw, noise.raw are used).
 * SCENARIO: steady (default), stall, jitter, music48.
 */
public final class CallSim {

    private static final int RATE = 16000;
    private static final int PACKET = 320;          // 20 ms from the phone
    private static final int PIECE = 320;           // AudioInput's
    private static final int TRACK = RATE * 256 / 1000;   // the AudioTrack's buffer
    private static final int AIR = RATE * 70 / 1000;      // out of the speaker, into the microphone's buffer

    private static short[] read(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            final byte[] bytes = new byte[(int) in.length()];
            in.readFully(bytes);
            final short[] samples = new short[bytes.length / 2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
            return samples;
        }
    }

    private static void write(File file, short[] samples) throws IOException {
        final ByteBuffer bytes = ByteBuffer.allocate(2 * samples.length).order(ByteOrder.LITTLE_ENDIAN);
        bytes.asShortBuffer().put(samples);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes.array());
        }
    }

    private static short clip(double value) {
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(value)));
    }

    public static void main(String[] args) throws Exception {
        final File dir = new File(args[0]);
        final String scenario = args.length > 1 ? args[1] : "steady";
        final boolean stall = scenario.equals("stall");
        final boolean jitter = scenario.equals("jitter");
        final boolean music48 = scenario.equals("music48");
        final short[] far = read(new File(dir, "ref.raw"));
        final short[] near = read(new File(dir, "near.raw"));
        final short[] noise = read(new File(dir, "noise.raw"));
        final int n = Math.min(far.length, Math.min(near.length, noise.length)) / PACKET * PACKET;
        final Random random = new Random(1);

        // The phone's packets: one every 20 ms from 0.5 s on, a little early
        // or late; in "stall" nothing for 600 ms at 20 s, then the rest.
        final int packets = n / PACKET;
        final long[] writeAt = new long[packets];       // in samples of the clock
        for (int p = 0; p < packets; p++) {
            long at = RATE / 2 + (long) p * PACKET;
            if (stall && at >= 20L * RATE) {
                at += RATE * 600 / 1000;
            }
            if (jitter) {
                at += random.nextInt(RATE * 8 / 1000);
                if (p % 500 == 499) {
                    at += RATE * 45 / 1000;         // a hiccup of the playback thread
                }
            }
            writeAt[p] = p > 0 ? Math.max(at, writeAt[p - 1]) : at;
        }

        // Pass 1, the AudioTrack: it starts playing when its buffer has
        // filled for the first time; after that it plays what it has, and
        // silence when it has nothing (and then the next sound at once).
        final long length = writeAt[packets - 1] + TRACK + RATE;
        final double[] played = new double[(int) length];
        final boolean[] empty = new boolean[packets];
        int next = 0;
        long queued = 0;       // samples written
        long out = 0;          // samples played
        boolean started = false;
        for (int t = 0; t < length; t++) {
            while (next < packets && writeAt[next] <= t) {
                empty[next] = queued == out;
                queued += PACKET;
                next++;
            }
            if (!started && queued - out >= TRACK) {
                started = true;
            }
            if (started && out < queued) {
                played[t] = far[(int) out];
                out++;
            }
        }

        // The cabin: direct sound, a few reflections, a short tail; then AIR.
        final double[] room = new double[RATE * 50 / 1000];
        room[40] = 1.0;
        final Random rooms = new Random(7);
        for (int i = 0; i < 6; i++) {
            room[40 + 8 + rooms.nextInt(180)] += rooms.nextDouble() * 1.2 - 0.6;
        }
        for (int i = 40; i < room.length; i++) {
            room[i] += 0.3 * rooms.nextGaussian() * Math.exp(-6.9 * i / (0.07 * RATE));
        }
        final short[] mic = new short[(int) length];
        final short[] echo = new short[(int) length];
        for (int t = 0; t < length; t++) {
            double sum = 0;
            final int from = t - AIR;
            for (int k = 0; k < room.length && from - k >= 0; k++) {
                sum += played[from - k] * room[k];
            }
            // honda_sim.py writes the far end at half scale and the driver's
            // voice at about a quarter of that: the echo as loud as the voice.
            echo[t] = clip(0.3 * sum);
            mic[t] = clip(echo[t] + (t < n ? near[t] + noise[t] : 0));
        }

        // Pass 2, the app: the playback thread tells the tap of each packet
        // when it writes it, the microphone's thread processes each piece
        // when it has read it (a little late; in "jitter" now and then 60 ms
        // late, with the pieces that gathered read in a row).
        final long[] clock = new long[1];
        final EchoCanceller canceller = new EchoCanceller(new EchoCanceller.Clock() {
            @Override
            public long nanos() {
                return clock[0];
            }
        });
        final int[] kept = {-1};
        clock[0] = 0;
        final EchoCanceller.Session session = canceller.open(EchoCanceller.speex(), new EchoCanceller.DelayStore() {
            @Override
            public int delayMs() {
                return -1;
            }

            @Override
            public void delayMs(int delayMs) {
                kept[0] = delayMs;
            }
        }, RATE, 1, 16);
        if (session == null) {
            throw new IllegalStateException("no session: " + canceller.refusal());
        }
        final EchoCanceller.Tap tap = music48 ? canceller.tap(3 * RATE, 2, 16) : canceller.tap(RATE, 1, 16);
        final short[] cleaned = new short[(int) length];
        final byte[] packet = new byte[music48 ? PACKET * 3 * 4 : PACKET * 2];
        final byte[] piece = new byte[2 * PIECE];
        final int pieces = (int) (length / PIECE);
        int written = 0;
        long hiccup = 0;
        long busy = 0;
        for (int k = 1; k <= pieces; k++) {
            long readAt = (long) k * PIECE + (jitter ? random.nextInt(RATE * 6 / 1000) : RATE / 1000);
            if (jitter && k % 700 == 0) {
                hiccup = (long) k * PIECE + RATE * 60 / 1000;
            }
            readAt = Math.max(readAt, hiccup);
            while (written < packets && writeAt[written] <= readAt) {
                clock[0] = writeAt[written] * 1000000000L / RATE;
                final int base = written * PACKET;
                if (music48) {
                    // The same sound as 48 kHz stereo: each sample three times, both channels.
                    for (int i = 0; i < PACKET * 3; i++) {
                        final short value = far[base + i / 3];
                        packet[4 * i] = (byte) value;
                        packet[4 * i + 1] = (byte) (value >> 8);
                        packet[4 * i + 2] = (byte) value;
                        packet[4 * i + 3] = (byte) (value >> 8);
                    }
                } else {
                    for (int i = 0; i < PACKET; i++) {
                        packet[2 * i] = (byte) far[base + i];
                        packet[2 * i + 1] = (byte) (far[base + i] >> 8);
                    }
                }
                tap.played(packet, packet.length, 1f, empty[written]);
                written++;
            }
            clock[0] = readAt * 1000000000L / RATE;
            final int from = (k - 1) * PIECE;
            for (int i = 0; i < PIECE; i++) {
                piece[2 * i] = (byte) mic[from + i];
                piece[2 * i + 1] = (byte) (mic[from + i] >> 8);
            }
            final long before = System.nanoTime();
            session.process(piece, piece.length);
            busy += System.nanoTime() - before;
            for (int i = 0; i < PIECE; i++) {
                cleaned[from + i] = (short) ((piece[2 * i] & 0xff) | (piece[2 * i + 1] << 8));
            }
            if (k % 250 == 0) {
                System.out.printf("%5.1f s  %s%n", k * PIECE / (double) RATE, session.describe());
            }
        }
        final String last = session.describe();
        session.close();
        write(new File(dir, "callsim-mic.raw"), mic);
        write(new File(dir, "callsim-out.raw"), cleaned);

        // The echo left where the far end talks alone, and the driver's voice
        // where the driver talks alone, in stretches of 20 ms; the output is
        // 10 ms late.
        System.out.println("scenario " + scenario + ": " + last + " | delay kept " + kept[0] + " ms | "
                + String.format("%.1f", busy / 1e7 / (length / (double) RATE)) + "% of a core here");
        for (int[] span : new int[][] {{0, 5}, {5, 10}, {10, 20}, {20, 23}, {23, 30}, {30, (int) (length / RATE)}}) {
            double micEcho = 0, outEcho = 0, micVoice = 0, outVoice = 0;
            int echoOnly = 0, voiceOnly = 0;
            for (int at = span[0] * RATE; at + PIECE + 160 <= Math.min(span[1] * RATE, length); at += PIECE) {
                double e = 0, v = 0;
                for (int i = 0; i < PIECE; i++) {
                    e += (double) echo[at + i] * echo[at + i];
                    v += at + i < n ? (double) near[at + i] * near[at + i] : 0;
                }
                final boolean echoOn = e / PIECE > 100.0 * 100.0;
                final boolean voiceOn = v / PIECE > 100.0 * 100.0;
                if (echoOn == voiceOn) {
                    continue;
                }
                double in = 0, res = 0;
                for (int i = 0; i < PIECE; i++) {
                    in += (double) mic[at + i] * mic[at + i];
                    res += (double) cleaned[at + i + 160] * cleaned[at + i + 160];
                }
                if (echoOn) {
                    micEcho += in;
                    outEcho += res;
                    echoOnly++;
                } else {
                    micVoice += in;
                    outVoice += res;
                    voiceOnly++;
                }
            }
            System.out.printf("  %2d-%2d s: echo %s, driver's voice %s%n", span[0], span[1],
                    echoOnly < 5 ? "   -   " : String.format("%5.1f dB", 10 * Math.log10((outEcho + 1) / (micEcho + 1))),
                    voiceOnly < 5 ? "   -   " : String.format("%5.1f dB", 10 * Math.log10((outVoice + 1) / (micVoice + 1))));
        }
    }
}
