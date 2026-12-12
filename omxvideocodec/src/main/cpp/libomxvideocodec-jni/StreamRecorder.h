#pragma once

#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <deque>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

// Records a session's video for analysis on a computer, in the folder the
// app passes (the log folder on the USB stick when there is one):
//
//   video-<time>.h264   the stream as received (Annex B: ffmpeg, VLC and
//                       stream analysers open it as is)
//   video-<time>.idx    one line per message: arrival in ms, size, timestamp,
//                       to replay it with its original timing
//   frames-<time>.csv   one line per frame shown: arrival and display time,
//                       latency, size, keyframe
//
// Files are written by a thread of their own, so a slow USB stick never holds
// up the video; past a memory budget, chunks are dropped and counted.
class StreamRecorder {
public:
    static StreamRecorder& instance();

    // From the app before a session; empty turns recording off.
    void setDirectory(const std::string& directory);

    // At codec start and stop.
    void start();
    void stop();

    // A video message as received (before any rewriting).
    void onMessage(const uint8_t* data, std::size_t size, int64_t timestampUs, bool keyFrame);
    // A frame reached the screen.
    void onShown(int64_t timestampUs);

    // For the statistics overlay: "" when off, "rec 1.2 MB 345 f" when on.
    std::string describe();

private:
    StreamRecorder() = default;

    struct Chunk {
        enum Kind { Video, Index, Frame } kind;
        std::vector<uint8_t> data;
        std::string text;
    };

    struct Arrival {
        int64_t timestampUs;
        int64_t arrivalNs;
        uint32_t bytes;
        bool keyFrame;
    };

    void run();
    void enqueue(Chunk&& chunk);
    static int64_t nowNs();

    std::mutex mutex_;
    std::condition_variable cond_;
    std::thread writer_;
    std::deque<Chunk> queue_;
    std::size_t queuedBytes_ = 0;
    bool running_ = false;
    bool quit_ = false;

    std::string directory_;
    std::string status_;
    FILE* video_ = nullptr;
    FILE* index_ = nullptr;
    FILE* frames_ = nullptr;
    int64_t startNs_ = 0;
    uint64_t videoBytes_ = 0;
    uint64_t messages_ = 0;
    uint64_t shown_ = 0;
    uint64_t dropped_ = 0;
    bool videoFull_ = false;

    static constexpr std::size_t kArrivalRing = 512;
    Arrival arrivals_[kArrivalRing] = {};
    uint32_t arrivalHead_ = 0;
};
