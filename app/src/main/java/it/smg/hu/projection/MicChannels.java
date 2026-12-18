package it.smg.hu.projection;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The Honda records the microphone in two channels (hw:0,1, 16 kHz stereo in
 * its asound.conf); asked for mono, ALSA averages them. To find out whether
 * one of the two carries less of the speakers' echo, AudioInput can record
 * both and send their average or just one (Avanzate > Honda), while the
 * statistics show each one's level. Also reads what the kernel really granted
 * the capture (/proc/asound), so the statistics show the Honda's real block.
 */
final class MicChannels {

    /** Avanzate > Honda > "Canale del microfono". */
    static final int MONO = 0;
    static final int BOTH = 1;
    static final int LEFT = 2;
    static final int RIGHT = 3;

    private MicChannels() {
    }

    /**
     * Interleaved 16-bit stereo (little endian) to mono: the average of the
     * two (BOTH or MONO), or one of them. Returns the bytes written.
     */
    static int toMono(byte[] stereo, int length, int pick, byte[] mono) {
        final int frames = length / 4;
        for (int f = 0; f < frames; f++) {
            final int at = 4 * f;
            final int left = (short) ((stereo[at] & 0xff) | (stereo[at + 1] << 8));
            final int right = (short) ((stereo[at + 2] & 0xff) | (stereo[at + 3] << 8));
            final int sample = pick == LEFT ? left : pick == RIGHT ? right : (left + right) >> 1;
            mono[2 * f] = (byte) sample;
            mono[2 * f + 1] = (byte) (sample >> 8);
        }
        return frames * 2;
    }

    /**
     * One capture PCM's hw_params, e.g. "16000 Hz 2 ch, period 256 (16 ms),
     * buffer 1024": rate, channels and what the kernel granted, the period
     * being how often the Honda hands a block over. Empty when closed or
     * unreadable.
     */
    static String describeHwParams(String content) {
        if (content == null || content.trim().isEmpty() || content.trim().startsWith("closed")) {
            return "";
        }
        final long rate = number(content, "rate:");
        final long channels = number(content, "channels:");
        final long period = number(content, "period_size:");
        final long buffer = number(content, "buffer_size:");
        final StringBuilder text = new StringBuilder();
        if (rate > 0) {
            text.append(rate).append(" Hz");
        }
        if (channels > 0) {
            text.append(' ').append(channels).append(" ch");
        }
        if (period > 0) {
            text.append(", period ").append(period);
            if (rate > 0) {
                text.append(" (").append(Math.round(period * 1000.0 / rate)).append(" ms)");
            }
        }
        if (buffer > 0) {
            text.append(", buffer ").append(buffer);
        }
        return text.toString();
    }

    /** The first number after {@code key} at the start of a line, or -1. */
    static long number(String content, String key) {
        int from = 0;
        while (from < content.length()) {
            int end = content.indexOf('\n', from);
            if (end < 0) {
                end = content.length();
            }
            final String line = content.substring(from, end).trim();
            if (line.startsWith(key)) {
                final String rest = line.substring(key.length()).trim();
                int digits = 0;
                while (digits < rest.length() && Character.isDigit(rest.charAt(digits))) {
                    digits++;
                }
                if (digits > 0) {
                    try {
                        return Long.parseLong(rest.substring(0, digits));
                    } catch (NumberFormatException ignored) {
                        return -1;
                    }
                }
                return -1;
            }
            from = end + 1;
        }
        return -1;
    }

    /**
     * The capture PCMs open now on card 0, e.g. "pcm1c 16000 Hz 2 ch, period
     * 256 (16 ms), buffer 1024"; empty if none or /proc/asound cannot be read.
     */
    static String openCaptures() {
        final File[] pcms = new File("/proc/asound/card0").listFiles();
        if (pcms == null) {
            return "";
        }
        final StringBuilder text = new StringBuilder();
        for (File pcm : pcms) {
            final String name = pcm.getName();
            if (!name.startsWith("pcm") || !name.endsWith("c")) {
                continue;
            }
            final String described = describeHwParams(read(new File(pcm, "sub0/hw_params")));
            if (described.isEmpty()) {
                continue;
            }
            if (text.length() > 0) {
                text.append(" | ");
            }
            text.append(name).append(' ').append(described);
        }
        return text.toString();
    }

    /**
     * True when openCaptures() shows a recording on the card's first device.
     * The Honda's microphone is on the second (pcm1c, "aux" in its
     * asound.conf); when that one is taken, its sound driver does not refuse
     * the recording: it opens the first device instead (pcm0c, ALSA's
     * "default"), which has no microphone and, running at 16 kHz, keeps the
     * voice's output from opening at 48 kHz.
     *
     * That nothing else ever records on the first device is read from the
     * driver's code, not seen in the car: so this alone does not condemn a
     * recording, anySound() has its say too.
     */
    static boolean onFallback(String captures) {
        return captures != null && (captures.startsWith("pcm0c ") || captures.contains("| pcm0c "));
    }

    /**
     * True when the first length bytes of data hold anything but digital
     * silence. The device without a microphone gives zeros and nothing else
     * (every recording of the evening of 17 December 2026: "peak -inf dB");
     * a microphone does not, even in a silent car: its own noise moves the
     * last bit.
     */
    static boolean anySound(byte[] data, int length) {
        final int end = data == null ? 0 : Math.min(length, data.length);
        for (int i = 0; i < end; i++) {
            if (data[i] != 0) {
                return true;
            }
        }
        return false;
    }

    private static String read(File file) {
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            final byte[] buffer = new byte[1024];
            final StringBuilder text = new StringBuilder();
            int n;
            while ((n = in.read(buffer)) > 0 && text.length() < 4096) {
                text.append(new String(buffer, 0, n, "US-ASCII"));
            }
            return text.toString();
        } catch (IOException | SecurityException e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
