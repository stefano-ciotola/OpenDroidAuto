package it.smg.hu.projection;

import android.media.AudioTrack;

import java.util.ArrayList;
import java.util.List;

import it.smg.libs.common.Log;

/**
 * The tracks this application has playing, so that they can all be ended
 * before its process ends.
 *
 * On the Honda a voice (Siri, the navigator) plays on an "interruption"
 * stream: when such a track starts, the head unit takes the music off the
 * driver's speaker, and it puts it back when the track is paused or stopped
 * (its own AudioTrack does both, inside the application's process). A
 * process that ends with the track still playing never says "over", and the
 * driver's speaker stays without music, for the radio too, until the head
 * unit restarts (InterruptionMark tells the whole story).
 *
 * The playback threads end their own tracks; this is for the ways out that
 * do not wait for them: the Exit button and widget, and a crash.
 */
public final class LiveTracks {

    private static final String TAG = "LiveTracks";

    private static final List<AudioTrack> tracks_ = new ArrayList<>();

    private LiveTracks() {
    }

    static void add(AudioTrack track) {
        if (track == null) {
            return;
        }
        synchronized (tracks_) {
            tracks_.add(track);
        }
    }

    static void remove(AudioTrack track) {
        synchronized (tracks_) {
            tracks_.remove(track);
        }
    }

    /** How long the ways out wait for the tracks to be paused: a sound server that does not answer must not keep them. */
    private static final long WAY_OUT_MS = 600;

    /**
     * pauseAll() for the ways out of the process: on a thread of its own and
     * waited for only a moment, so that a sound server which does not answer
     * cannot keep the application from closing. Never throws.
     */
    public static void pauseAllBeforeLeaving() {
        try {
            synchronized (tracks_) {
                if (tracks_.isEmpty()) {
                    return;
                }
            }
            final Thread pausing = new Thread(LiveTracks::pauseAll, "ODA-tracks-out");
            pausing.setDaemon(true);
            pausing.start();
            pausing.join(WAY_OUT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            // Nothing may stop the way out.
        }
    }

    /**
     * Pauses every track that is playing. Returns how many. Never throws:
     * it runs on the way out, where nothing may stop the rest.
     */
    public static int pauseAll() {
        final List<AudioTrack> tracks;
        synchronized (tracks_) {
            tracks = new ArrayList<>(tracks_);
        }
        int paused = 0;
        for (AudioTrack track : tracks) {
            try {
                if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                    final int streamType = track.getStreamType();
                    track.pause();
                    paused++;
                    // The Honda has been told this voice is over: nothing is owed for it.
                    it.smg.hu.manager.Interruptions.onClosed(streamType);
                }
            } catch (Throwable e) {
                // Released under us by its own thread: it has ended already.
            }
        }
        if (paused > 0) {
            try {
                if (Log.isInfo()) Log.i(TAG, paused + " track(s) paused before leaving");
            } catch (Throwable ignored) {
                // The log may be shut down already.
            }
        }
        return paused;
    }
}
