package it.smg.hu.manager;

/** A single opportunity per foreground interval. A stale voice hint cannot
 * change the source after the user has left the player. */
final class VoiceRecovery {
    // aasdk/proto/AudioFocusTypeEnum.proto. GAIN_TRANSIENT is ambiguous
    // (e.g. a call). Only GAIN_NAVI is an explicit early guidance request.
    static boolean guidance(int request) { return request == 3; }

    private int generation;
    private boolean visible;
    private boolean requested;

    synchronized void visible(boolean value) {
        if (value == visible) return;
        generation++;
        visible = value;
        requested = false;
    }

    synchronized int ticket() { return visible && !requested ? generation : -1; }

    synchronized boolean claim(int ticket, long ageMs, boolean eligible, boolean interrupted,
                               int video, int audio, int projection) {
        if (!visible || requested || generation != ticket || ageMs < 0 || ageMs > 1000
                || !eligible || interrupted || video != projection || audio == projection) return false;
        // Only a factory radio source left over from resume. Never take a call,
        // voice command, external source or an unknown/disabled route.
        if (audio != 96 && audio != 196) return false;
        requested = true;
        return true;
    }
}
