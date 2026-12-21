package it.smg.hu.manager;

import it.smg.hu.manager.steering.ProjectionReturnPolicy;

/** Read-only snapshot of the factory unit, independent of the USB transport. */
final class StartupGate {
    enum State { UNKNOWN, OCCUPIED, RESUMING, READY }

    static State state(int opening, int disclaimer, int antitheft, int screenOff,
                       int video, boolean interrupted, boolean audioDone, boolean videoDone) {
        if (opening != 0 || disclaimer != 0 || antitheft != 0 || screenOff != 0 || interrupted
                || video == ProjectionReturnPolicy.VIDEO_CAMERA
                || video == ProjectionReturnPolicy.VIDEO_PHONE
                || video == ProjectionReturnPolicy.VIDEO_INCOMING_CALL
                || video == ProjectionReturnPolicy.VIDEO_SIRI) {
            return State.OCCUPIED;
        }
        return audioDone && videoDone ? State.READY : State.RESUMING;
    }

    static boolean fresh(long requestedAt, long now) {
        return now >= requestedAt && now - requestedAt < 1000;
    }

    /** Some firmware does not keep the resume flags set after boot. */
    static boolean canProbe(State state, long elapsed, boolean repairPending) {
        if (state == State.OCCUPIED) return false;
        return AutoStart.settleLeftMs(elapsed) == 0 || (state == State.READY && !repairPending);
    }

    private StartupGate() {}
}
