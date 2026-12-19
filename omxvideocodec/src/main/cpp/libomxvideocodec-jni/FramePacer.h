#pragma once

#include <cstdint>

// A small correction for transport/decoder jitter in a live 30 Hz stream.
// The sender also uses much slower rates for static screens. No fixed latency
// buffer: only restrain an early picture in a run of regularly timed frames.
class FramePacer {
public:
    static constexpr int64_t kMaxWaitUs = 10000;

    int64_t waitUs(int64_t pts, int64_t now) const {
        if (lastPts_ <= 0 || pts <= lastPts_ || now <= lastShow_) return 0;
        const int64_t delta = pts - lastPts_;
        const int64_t interval = now - lastShow_;
        if (!regular(delta) || !previousRegular_ || interval >= 32000) return 0;
        // Leave headroom for scheduling. A slow wakeup never moves an
        // accumulated deadline: the maximum applies to each new frame.
        const int64_t early = (delta < 32000 ? delta : 32000) - interval;
        if (early < 1000) return 0;
        return early < kMaxWaitUs ? early : kMaxWaitUs;
    }

    void shown(int64_t pts, int64_t now) {
        previousRegular_ = lastPts_ > 0 && pts > lastPts_ && regular(pts - lastPts_)
                && now > lastShow_ && now - lastShow_ < 65000;
        lastPts_ = pts;
        lastShow_ = now;
    }

private:
    static bool regular(int64_t us) { return us >= 27000 && us <= 40000; }

    int64_t lastPts_ = 0;
    int64_t lastShow_ = 0;
    bool previousRegular_ = false;
};
