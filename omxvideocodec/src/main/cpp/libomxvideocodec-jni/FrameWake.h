#pragma once

#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <mutex>

// Called with the OMXSource mutex held. Only the renderer waits on this
// condition: it must never steal a notification from the codec's read().
class FrameWake {
public:
    using Clock = std::chrono::steady_clock;

    void arrived(int64_t pts) {
        latest_ = pts;
        interrupt();
    }

    void stop() {
        stopped_ = true;
        interrupt();
    }

    // True if pacing was skipped or interrupted. The latest accepted picture
    // matters even when OMX has already drained the compressed input queue.
    bool waitUntil(std::unique_lock<std::mutex>& lock, int64_t pts, Clock::time_point deadline) {
        if (stopped_ || latest_ != pts) return true;
        waiting_ = true;
        const bool interrupted = wake_.wait_until(lock, deadline, [this] { return !waiting_; });
        waiting_ = false;
        return interrupted;
    }

private:
    void interrupt() {
        if (waiting_) {
            waiting_ = false;
            wake_.notify_one();
        }
    }

    std::condition_variable wake_;
    int64_t latest_ = -1;
    bool stopped_ = false;
    bool waiting_ = false;
};
