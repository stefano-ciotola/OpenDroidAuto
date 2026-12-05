#pragma once

#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <string>

// Whether the software decoder keeps up with the stream, judged by its
// backlog. A decoder that keeps up, even with little to spare, empties the
// queue now and then; one that does not leaves frames queued and the picture
// drifts behind, until the source flushes its backlog (OMXSource's limit).
//
// A window of kWindowNs counts as behind when the queue never went below
// kBehindFrames frames in it, or the backlog was flushed in it or in the window
// before (after a flush the queue starts again from empty: the window that
// follows does not prove the decoder caught up). kWindows behind windows in a
// row make update() return true; counting then starts again.
//
// A draw blocked for kDrawStallNs or more means the screen took no frames
// (display off, or the projection covered by a head unit screen): the frames
// that piled up meanwhile are not the decoder's fault. Such a window stops the
// count, and counting resumes only once the queue has emptied again, or was
// flushed with the screen taking frames.
//
// The first version (3 December) counted the windows where the decoder waited
// for frames less than 3% of the time: true also for a decoder that keeps up
// with nothing to spare, and for one stuck behind a screen that takes no
// frames. In the car on 4 December it switched to the Nvidia decoder.
class SoftwareLoadMonitor {
public:
    static constexpr int64_t kWindowNs = 2000000000LL;
    static constexpr int kWindows = 5;
    static constexpr std::size_t kBehindFrames = 6;
    static constexpr int64_t kDrawStallNs = 150000000LL;

    // After each frame: the frames still queued once it was taken, the
    // source's backlog flushes so far, the time spent drawing it (0 when not
    // drawn) and the time now.
    bool update(std::size_t queued, uint64_t flushes, int64_t drawNs, int64_t nowNs) {
        if (windowStartNs_ == 0) {
            startWindow(queued, flushes, nowNs);
            return false;
        }
        if (queued < minQueued_) {
            minQueued_ = queued;
        }
        if (drawNs > maxDrawNs_) {
            maxDrawNs_ = drawNs;
        }
        if (nowNs - windowStartNs_ < kWindowNs) {
            return false;
        }

        const uint64_t windowFlushes = flushes - windowFlushes_;
        const bool stalled = maxDrawNs_ >= kDrawStallNs;
        const bool behind = minQueued_ >= kBehindFrames || windowFlushes > 0 || flushedLastWindow_;
        flushedLastWindow_ = !stalled && windowFlushes > 0;
        if (stalled) {
            armed_ = false;
            resetCount();
        } else if (!behind) {
            armed_ = true;
            resetCount();
        } else {
            if (windowFlushes > 0) {
                armed_ = true;
            }
            if (armed_) {
                ++behindWindows_;
                if (minQueued_ < spanMinQueued_) {
                    spanMinQueued_ = minQueued_;
                }
                spanFlushes_ += windowFlushes;
            }
        }
        startWindow(queued, flushes, nowNs);

        if (behindWindows_ >= kWindows) {
            char text[64];
            snprintf(text, sizeof(text), "queue min %u, flushes %llu",
                     static_cast<unsigned>(spanMinQueued_), static_cast<unsigned long long>(spanFlushes_));
            report_ = text;
            resetCount();
            return true;
        }
        return false;
    }

    // What the last report saw over its windows, for the overlay and the log.
    const std::string& report() const { return report_; }

private:
    static constexpr std::size_t kNone = static_cast<std::size_t>(-1);

    void startWindow(std::size_t queued, uint64_t flushes, int64_t nowNs) {
        windowStartNs_ = nowNs;
        windowFlushes_ = flushes;
        minQueued_ = queued;
        maxDrawNs_ = 0;
    }

    void resetCount() {
        behindWindows_ = 0;
        spanMinQueued_ = kNone;
        spanFlushes_ = 0;
    }

    int64_t windowStartNs_ = 0;
    uint64_t windowFlushes_ = 0;
    std::size_t minQueued_ = kNone;
    int64_t maxDrawNs_ = 0;
    bool armed_ = true;
    bool flushedLastWindow_ = false;
    int behindWindows_ = 0;
    std::size_t spanMinQueued_ = kNone;
    uint64_t spanFlushes_ = 0;
    std::string report_;
};
