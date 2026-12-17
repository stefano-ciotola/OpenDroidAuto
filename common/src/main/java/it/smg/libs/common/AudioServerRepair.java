package it.smg.libs.common;

import androidx.annotation.Keep;

/**
 * Frees a recording that is stuck inside the Honda's sound server
 * (common/src/main/cpp/audiofix, libjazzaudiofix.so, where the whole story
 * is): the microphone then answers "already in use" to every application
 * until the head unit restarts, unless the stuck input is released.
 *
 * A library of its own, loaded the first time it is needed: on a system
 * where it cannot load, or that lacks the two functions it looks up, every
 * call simply reports that nothing was done.
 */
@Keep
public final class AudioServerRepair {

    private static boolean tried_;
    private static boolean loaded_;

    private AudioServerRepair() {
    }

    private static synchronized boolean load() {
        if (!tried_) {
            tried_ = true;
            try {
                System.loadLibrary("jazzaudiofix");
                loaded_ = true;
            } catch (Throwable e) {
                Log.e("AudioServerRepair", "libjazzaudiofix.so did not load", e);
            }
        }
        return loaded_;
    }

    /**
     * Asks the sound server to release the inputs among the {@code span}
     * newest audio handles. Returns the newest handle (positive) when the
     * requests were made, a negative number when they could not be: it never
     * throws.
     */
    public static int releaseInputs(int span) {
        try {
            if (!load()) {
                return -100;
            }
            return nativeReleaseInputs(span);
        } catch (Throwable e) {
            Log.e("AudioServerRepair", "release failed", e);
            return -101;
        }
    }

    @Keep
    private static native int nativeReleaseInputs(int span);
}
