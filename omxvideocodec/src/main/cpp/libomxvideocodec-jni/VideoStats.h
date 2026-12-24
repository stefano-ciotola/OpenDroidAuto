#pragma once

#include "FrameIntervals.h"
#include <atomic>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>
#include <thread>

// Per-stage counters of the video path, summarised every couple of seconds in
// logcat and on the optional on-screen overlay:
//
//   RX   frames handed over by aasdk (one per Android Auto video message)
//   IN   frames OMXCodec pulled from OMXSource for the decoder
//   OUT  frames the decoder returned
//   SHOW frames queued to the native window
//
// plus arrival->display latency, the time each frame spends with the decoder
// ("dec": from OMXCodec taking it to the picture coming back), queue/decoder
// depth, drops, CPU usage and, where the kernel lets an app read them, the
// clocks the Tegra's video decoder is running at ("CLK").
// Every hook is a single branch while the collector is stopped.
class VideoStats {
public:
    static VideoStats& instance();

    void start();
    void stop();

    // Decoder test bench: every latency since benchReset(), for percentiles.
    void benchReset();
    // "shown 590 | lat avg 41 p50 38 p95 70 max 120 ms | in decoder max 1"
    std::string benchResult();
    bool enabled() const { return enabled_.load(std::memory_order_relaxed); }

    // One line describing the active decoder options; shown with every report.
    void setDecoderSummary(const std::string& summary);
    // One line describing the stream (SPS) and what the decoder made of it.
    void setStreamSummary(const std::string& summary);
    // Decoder output as reported once frames come out ("out 800x480 col 0x..."),
    // shown after the decoder summary.
    void setOutputSummary(const std::string& summary);

    // Hot-path hooks.
    void onReceived(size_t bytes, int64_t timestampUs);
    void onQueueLength(size_t length);
    void onDropped(size_t count);
    void onFed(bool hasSlice);
    void onDecoded();
    void onRendered(int64_t timestampUs, int64_t pacedUs = 0);
    void onKeyFrame(size_t bytes);
    // QP of a picture's first slice; kind 0 I, 1 P, 2 B (H264SliceInfo.h).
    void onSliceQp(int kind, int qp);
    // An empty input buffer handed to the decoder while no frame arrived.
    void onPush();
    // Early release parked an EMPTY_BUFFER_DONE (no frame was waiting).
    void onPark();
    // Time the output thread spent handing a shown frame back to OMXCodec.
    void onRelease(int64_t ns);
    // Software decoding: time to decode one access unit, and to upload and
    // draw one picture.
    void onDecodeTime(int64_t ns);
    void onDrawTime(int64_t ns);

    // Latest report, empty until the first window has closed. Any thread.
    std::string lastReport();

private:
    VideoStats() = default;
    VideoStats(const VideoStats&) = delete;
    VideoStats& operator=(const VideoStats&) = delete;

    struct Window {
        uint32_t rxFrames = 0;
        uint64_t rxBytes = 0;
        int64_t maxGapNs = 0;
        uint32_t senderGaps = 0;
        uint32_t rxGaps = 0;
        uint32_t showGaps = 0;
        FrameIntervals motion;
        uint32_t paced = 0;
        int64_t paceMaxUs = 0;
        uint32_t fedFrames = 0;
        uint32_t decodedFrames = 0;
        uint32_t shownFrames = 0;
        uint32_t latencyCount = 0;
        int64_t latencySumNs = 0;
        int64_t latencyMaxNs = 0;
        uint32_t dropped = 0;
        size_t maxQueue = 0;
        int64_t maxDecoderDepth = 0;
        uint32_t releaseCount = 0;
        int64_t releaseSumNs = 0;
        int64_t releaseMaxNs = 0;
        uint32_t decodeCount = 0;
        int64_t decodeSumNs = 0;
        int64_t decodeMaxNs = 0;
        uint32_t drawCount = 0;
        int64_t drawSumNs = 0;
        int64_t drawMaxNs = 0;
        uint32_t upCount = 0;
        int64_t upSumUs = 0;
        int64_t upMaxUs = 0;
        int64_t stampSpanUs = 0;
        int64_t arrivalSpanUs = 0;
        uint32_t qpCount[3] = {0, 0, 0};
        uint32_t qpSum[3] = {0, 0, 0};
    };

    struct Arrival {
        int64_t timestampUs;
        int64_t arrivalNs;
    };

    static constexpr uint32_t kArrivalRing = 128;
    static constexpr uint32_t kFedRing = 32;
    static constexpr int kReportIntervalMs = 2000;
    static constexpr int64_t kOffsetBucketNs = 15000000000LL;

    void run();
    void resetLocked();

    std::atomic<bool> enabled_{false};

    std::mutex mutex_;
    Window window_;
    int64_t lastArrivalNs_ = 0;
    int64_t lastShowNs_ = 0;
    int64_t lastShowPts_ = 0;
    Arrival arrivals_[kArrivalRing] = {};
    uint32_t arrivalHead_ = 0;
    // Upstream delay (see onReceived).
    int64_t offsetMinCurUs_ = 0;
    int64_t offsetMinPrevUs_ = 0;
    int64_t offsetBucketStartNs_ = 0;
    int64_t lastStampUs_ = 0;
    int64_t lastStampArrivalNs_ = 0;
    size_t queueLength_ = 0;
    // When each frame still with the decoder was handed to it, oldest first.
    int64_t fedAtNs_[kFedRing] = {};
    uint32_t fedHead_ = 0;
    uint32_t fedTail_ = 0;
    uint64_t fedTotal_ = 0;
    uint64_t decodedTotal_ = 0;
    uint64_t droppedTotal_ = 0;
    uint64_t keyFrames_ = 0;
    size_t lastKeyFrameBytes_ = 0;
    uint64_t pushTotal_ = 0;
    uint64_t parkTotal_ = 0;
    std::vector<float> benchLatenciesMs_;
    uint64_t benchShown_ = 0;
    int64_t benchMaxDepth_ = 0;
    std::string decoderSummary_;
    std::string streamSummary_;
    std::string outputSummary_;

    std::mutex reportMutex_;
    std::string lastReport_;

    std::mutex threadMutex_;
    std::condition_variable wakeup_;
    bool quit_ = false;
    std::thread thread_;
};
