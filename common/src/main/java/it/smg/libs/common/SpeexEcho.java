package it.smg.libs.common;

import androidx.annotation.Keep;

/**
 * The echo canceller's native side (common/src/main/cpp/aec, libjazzaec.so):
 * speexdsp's adaptive filter with JazzPlay's own search for the delay.
 *
 * A library of its own, loaded the first time it is asked for and never at
 * start-up: if it could not load on some head unit, only the echo canceller
 * would be missing ({@link #load()} says so), not the app.
 */
@Keep
public final class SpeexEcho {

    /** What {@link #nativeStats} fills, in this order. */
    public static final int STAT_DELAY_MS = 0;
    public static final int STAT_LOCKED = 1;
    public static final int STAT_RELOCKS = 2;
    public static final int STAT_AT_EDGE = 3;
    public static final int STAT_ERLE_DB = 4;
    public static final int STAT_SCORE_PCT = 5;
    public static final int STAT_FAR_ACTIVE = 6;
    public static final int STATS = 7;

    private static boolean tried_;
    private static boolean loaded_;
    private static String error_ = "";

    private SpeexEcho() {
    }

    /** True once the library is there; false, with {@link #loadError()}, if it could not load. */
    public static synchronized boolean load() {
        if (!tried_) {
            tried_ = true;
            try {
                // The old linker of this head unit does not look for a
                // library's own dependencies in the app's folder: the C++
                // runtime, if this one was linked against it, has to be
                // loaded first (Log does the same; a second time is free).
                try {
                    System.loadLibrary("c++_shared");
                } catch (Throwable ignored) {
                    // Not needed then, or the next line says so.
                }
                System.loadLibrary("jazzaec");
                loaded_ = true;
            } catch (Throwable e) {
                error_ = e.getClass().getSimpleName();
                Log.e("SpeexEcho", "libjazzaec.so did not load", e);
            }
        }
        return loaded_;
    }

    public static synchronized String loadError() {
        return error_;
    }

    /** A canceller, or 0 without memory. noiseSuppressDb: 0 to 30. */
    @Keep
    public static native long nativeCreate(int noiseSuppressDb);

    @Keep
    public static native void nativeDestroy(long handle);

    /** The delay the last session ended with, to start from. */
    @Keep
    public static native void nativeHint(long handle, int delayMs);

    /**
     * {@code samples} (a multiple of 160) of 16-bit PCM in {@code mic}, in the
     * machine's byte order, changed in place; {@code ref}: what was played at
     * the same place of the timeline. Returns the samples done, negative if
     * nothing was.
     */
    @Keep
    public static native int nativeProcess(long handle, byte[] mic, short[] ref, int samples);

    @Keep
    public static native void nativeStats(long handle, int[] out);
}
