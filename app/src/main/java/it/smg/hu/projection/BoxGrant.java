package it.smg.hu.projection;

/** One confirmation of a recent adapter grant for a running channel with no data or a silent start.
 * Accessed by the control strand. The audio strands publish through AudioStats. */
final class BoxGrant {
    // AudioFocusTypeEnum.proto. GAIN_TRANSIENT can also be a call.
    static final int MEDIA = 1;
    static final int GUIDANCE = 3;
    // AudioFocusStateEnum.proto, GAIN_TRANSIENT_GUIDANCE_ONLY.
    private static final int GUIDANCE_REPLY = 7;

    static boolean prepareGuidance(int request, int response, boolean ready, boolean micOpen, int leadInMs) {
        return request == GUIDANCE && response == GUIDANCE_REPLY && ready && !micOpen && leadInMs == 0;
    }

    private int pending;
    private AudioStats.StartProblem problem = AudioStats.StartProblem.NONE;

    private long grantAt;
    private long lastMedia = -1;
    private long lastGuidance = -1;

    AudioStats.StartProblem problem() { return problem; }

    void observe(int request, long now) {
        pending = request;
        grantAt = now;
    }

    boolean claim(int request, long now, boolean ready, boolean micOpen) {
        problem = AudioStats.StartProblem.NONE;
        if (pending != request) return false;
        pending = 0;
        if (!ready || micOpen || now - grantAt < 2000 || now - grantAt > 3500) return false;
        if (request == MEDIA && (lastMedia < 0 || now - lastMedia >= 30000)) {
            problem = AudioStats.startProblem("media", grantAt, now);
            if (problem == AudioStats.StartProblem.NONE) return false;
            lastMedia = now;
            return true;
        }
        if (request == GUIDANCE && (lastGuidance < 0 || now - lastGuidance >= 30000)) {
            problem = AudioStats.startProblem("speech", grantAt, now);
            if (problem == AudioStats.StartProblem.NONE) problem = AudioStats.startProblem("system", grantAt, now);
            if (problem == AudioStats.StartProblem.NONE) return false;
            lastGuidance = now;
            return true;
        }
        return false;
    }
}
