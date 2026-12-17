package it.smg.hu.projection;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * What the kernel says about the Honda's sound devices (/proc/asound), read
 * to know which one a recording really got.
 *
 * The head unit's microphone is one device, card 0 device 1 ("aux" in its
 * asound.conf), and one recording at a time can have it. When it is taken,
 * the Honda's audio driver does not refuse the recording: it quietly opens
 * the card's default device instead (device 0), where there is no microphone.
 * The application then records perfect silence and is told all is well, and
 * that device, running at the microphone's 16 kHz, makes the voice output
 * (device 2) play at a third of its speed. Seen in the car on 17 December
 * 2026: nobody heard the driver and Siri spoke in slow motion, both from a
 * microphone that a recording stuck hours earlier still held.
 *
 * A device that is taken stays taken for good in one case: a recording still
 * open when the head unit goes to sleep is found "suspended" when it wakes,
 * and the driver never closes a suspended device (it returns without doing
 * it, then forgets the device). Only a restart of the head unit frees it.
 *
 * So the state of these devices is looked at before a recording opens, after
 * it has, and before it closes (MicGuard). Parsing is apart from reading, to
 * be tested on a PC.
 */
final class MicDevice {

    /** The Honda's microphone: card 0, device 1, capture. */
    static final String MICROPHONE = "/proc/asound/card0/pcm1c/sub0/status";
    /** What its driver opens instead when the microphone is taken: device 0, capture. No sound there. */
    static final String FALLBACK = "/proc/asound/card0/pcm0c/sub0/status";
    /** The output of the voice (the navigator interruption): device 2, playback. */
    static final String VOICE_OUTPUT = "/proc/asound/card0/pcm2p/sub0/status";

    /** The kernel's name of a device that went to sleep open. */
    static final String SUSPENDED = "SUSPENDED";
    static final String RUNNING = "RUNNING";

    /** One device as its status file tells it. */
    static final class Pcm {
        /** False when the status could not be read: nothing is known, and nothing is decided on it. */
        final boolean known;
        /** Someone has it open. */
        final boolean open;
        /** RUNNING, PREPARED, XRUN, SUSPENDED...; empty when closed or not known. */
        final String state;
        /** The process that opened it, -1 when not told. */
        final int ownerPid;

        private Pcm(boolean known, boolean open, String state, int ownerPid) {
            this.known = known;
            this.open = open;
            this.state = state;
            this.ownerPid = ownerPid;
        }

        static Pcm unknown() {
            return new Pcm(false, false, "", -1);
        }

        static Pcm closed() {
            return new Pcm(true, false, "", -1);
        }

        static Pcm open(String state, int ownerPid) {
            return new Pcm(true, true, state == null ? "" : state, ownerPid);
        }

        boolean suspended() {
            return open && SUSPENDED.equals(state);
        }

        boolean running() {
            return open && RUNNING.equals(state);
        }

        /** "closed", "RUNNING pid 114", "?" when not known. */
        String describe() {
            if (!known) {
                return "?";
            }
            if (!open) {
                return "closed";
            }
            return (state.isEmpty() ? "open" : state) + (ownerPid >= 0 ? " pid " + ownerPid : "");
        }
    }

    private MicDevice() {
    }

    /**
     * A status file's text: "closed", or lines such as "state: RUNNING" and
     * "owner_pid   : 114". Null (the file could not be read) is not known.
     */
    static Pcm parse(String text) {
        if (text == null) {
            return Pcm.unknown();
        }
        final String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return Pcm.unknown();
        }
        if (trimmed.equals("closed")) {
            return Pcm.closed();
        }
        String state = "";
        int owner = -1;
        boolean any = false;
        for (String line : trimmed.split("\n")) {
            final int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            final String key = line.substring(0, colon).trim();
            final String value = line.substring(colon + 1).trim();
            if (key.equals("state")) {
                state = value;
                any = true;
            } else if (key.equals("owner_pid")) {
                try {
                    owner = Integer.parseInt(value);
                    any = true;
                } catch (NumberFormatException ignored) {
                    // Left at -1.
                }
            }
        }
        // Text that is neither: a kernel that words it differently. Open, since it is not "closed".
        return any ? Pcm.open(state, owner) : Pcm.unknown();
    }

    static Pcm read(String path) {
        return parse(readText(path));
    }

    static Pcm microphone() {
        return read(MICROPHONE);
    }

    static Pcm fallback() {
        return read(FALLBACK);
    }

    static Pcm voiceOutput() {
        return read(VOICE_OUTPUT);
    }

    private static String readText(String path) {
        InputStream in = null;
        try {
            in = new FileInputStream(new File(path));
            final byte[] buffer = new byte[512];
            final StringBuilder text = new StringBuilder();
            int n;
            while ((n = in.read(buffer)) > 0 && text.length() < 2048) {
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
                    // Read already.
                }
            }
        }
    }
}
