package it.smg.hu.projection;

/** One confirmation of a recent adapter grant for an empty, running channel.
 * Accessed by the control strand. The audio strands publish through AudioStats. */
final class BoxGrant {
    // AudioFocusTypeEnum.proto. GAIN_TRANSIENT can also be a call.
    static final int MEDIA = 1;
    static final int GUIDANCE = 3;
    private int pending;
    private long grantAt;
    private long lastMedia = -1;
    private long lastGuidance = -1;

    void observe(int request, long now) {
        pending = request;
        grantAt = now;
    }

    boolean claim(int request, long now, boolean ready, boolean micOpen) {
        if (pending != request) return false;
        pending = 0;
        if (!ready || micOpen || now - grantAt < 2000 || now - grantAt > 3500) return false;
        if (request == MEDIA && (lastMedia < 0 || now - lastMedia >= 30000)
                && AudioStats.waitingForFirstPacket("media", grantAt)) {
            lastMedia = now;
            return true;
        }
        if (request == GUIDANCE && (lastGuidance < 0 || now - lastGuidance >= 30000)
                && (AudioStats.waitingForFirstPacket("speech", grantAt)
                || AudioStats.waitingForFirstPacket("system", grantAt))) {
            lastGuidance = now;
            return true;
        }
        return false;
    }
}
