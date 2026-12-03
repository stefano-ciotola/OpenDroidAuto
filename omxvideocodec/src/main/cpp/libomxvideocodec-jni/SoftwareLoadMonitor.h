#pragma once

#include <cstdint>

// Whether the software decoder keeps up with the stream. A decoder that keeps
// up waits now and then for the next frame; one that does not finds the next
// frame already queued every time, and the frames pile up. When in kWindows
// windows of kWindowNs in a row it waited less than kIdleThreshold of the
// time, update() returns true, once.
class SoftwareLoadMonitor {
public:
    static constexpr int64_t kWindowNs = 2000000000LL;
    static constexpr int kWindows = 5;
    static constexpr double kIdleThreshold = 0.03;

    // After each read: the time spent waiting for that frame, and the time now.
    bool update(int64_t waitedNs, int64_t nowNs) {
        if (windowStartNs_ == 0) {
            windowStartNs_ = nowNs;
            return false;
        }
        waitedNs_ += waitedNs;
        const int64_t elapsedNs = nowNs - windowStartNs_;
        if (elapsedNs < kWindowNs) {
            return false;
        }
        lastIdle_ = static_cast<double>(waitedNs_) / static_cast<double>(elapsedNs);
        busyWindows_ = lastIdle_ < kIdleThreshold ? busyWindows_ + 1 : 0;
        windowStartNs_ = nowNs;
        waitedNs_ = 0;
        if (busyWindows_ >= kWindows && !reported_) {
            reported_ = true;
            return true;
        }
        return false;
    }

    // Share of the last window spent waiting for frames.
    double lastIdle() const { return lastIdle_; }

private:
    int64_t windowStartNs_ = 0;
    int64_t waitedNs_ = 0;
    int busyWindows_ = 0;
    bool reported_ = false;
    double lastIdle_ = 1.0;
};
