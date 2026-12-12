#include "StreamRecorder.h"
#include <Log.h>
#include <cerrno>
#include <chrono>
#include <cstring>
#include <ctime>
#include <sys/prctl.h>

namespace {

// Queued and not yet written: past this, chunks are dropped.
constexpr std::size_t kMaxQueuedBytes = 16u * 1024u * 1024u;
// A phone at 8 Mb/s fills this in about six minutes; the box in hours.
constexpr uint64_t kMaxVideoBytes = 400ull * 1024ull * 1024ull;
constexpr auto kFlushInterval = std::chrono::seconds(1);

std::string timeStamp() {
    char text[32];
    const std::time_t now = std::time(nullptr);
    std::tm local {};
    localtime_r(&now, &local);
    strftime(text, sizeof(text), "%Y%m%d-%H%M%S", &local);
    return text;
}

FILE* openFile(const std::string& path, std::string* error) {
    FILE* file = fopen(path.c_str(), "wb");
    if (file == nullptr && error->empty()) {
        *error = "cannot write " + path + ": " + strerror(errno);
    }
    return file;
}

std::string millis(int64_t ns) {
    char text[32];
    snprintf(text, sizeof(text), "%lld.%d", static_cast<long long>(ns / 1000000),
             static_cast<int>((ns / 100000) % 10));
    return text;
}

} // namespace

StreamRecorder& StreamRecorder::instance() {
    static StreamRecorder recorder;
    return recorder;
}

int64_t StreamRecorder::nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count();
}

void StreamRecorder::setDirectory(const std::string& directory) {
    std::lock_guard<std::mutex> lock(mutex_);
    directory_ = directory;
}

void StreamRecorder::start() {
    stop();
    std::unique_lock<std::mutex> lock(mutex_);
    status_.clear();
    if (directory_.empty()) {
        return;
    }
    std::string base = directory_;
    if (base.back() != '/') {
        base += '/';
    }
    const std::string stamp = timeStamp();
    std::string error;
    video_ = openFile(base + "video-" + stamp + ".h264", &error);
    index_ = openFile(base + "video-" + stamp + ".idx", &error);
    frames_ = openFile(base + "frames-" + stamp + ".csv", &error);
    if (video_ == nullptr || index_ == nullptr || frames_ == nullptr) {
        if (video_ != nullptr) fclose(video_);
        if (index_ != nullptr) fclose(index_);
        if (frames_ != nullptr) fclose(frames_);
        video_ = index_ = frames_ = nullptr;
        status_ = "rec error";
        Log_e("stream recorder: %s", error.c_str());
        return;
    }
    fputs("# arrival_ms,bytes,timestamp_us,key\n", index_);
    fputs("frame,timestamp_us,arrival_ms,shown_ms,latency_ms,bytes,key\n", frames_);

    startNs_ = nowNs();
    videoBytes_ = messages_ = shown_ = dropped_ = 0;
    videoFull_ = false;
    arrivalHead_ = 0;
    queue_.clear();
    queuedBytes_ = 0;
    quit_ = false;
    running_ = true;
    status_.clear();
    writer_ = std::thread(&StreamRecorder::run, this);
    if (Log::isInfo()) Log_i("stream recorder: writing %svideo-%s.*", base.c_str(), stamp.c_str());
}

void StreamRecorder::stop() {
    std::thread writer;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!running_) {
            return;
        }
        running_ = false;
        quit_ = true;
        writer = std::move(writer_);
    }
    cond_.notify_one();
    if (writer.joinable()) {
        writer.join();
    }
    std::lock_guard<std::mutex> lock(mutex_);
    if (video_ != nullptr) fclose(video_);
    if (index_ != nullptr) fclose(index_);
    if (frames_ != nullptr) fclose(frames_);
    video_ = index_ = frames_ = nullptr;
    if (Log::isInfo()) Log_i("stream recorder: %llu messages, %llu frames shown, %llu chunks dropped",
                             static_cast<unsigned long long>(messages_), static_cast<unsigned long long>(shown_),
                             static_cast<unsigned long long>(dropped_));
}

void StreamRecorder::enqueue(Chunk&& chunk) {
    const std::size_t bytes = chunk.data.size() + chunk.text.size();
    if (queuedBytes_ + bytes > kMaxQueuedBytes) {
        ++dropped_;
        return;
    }
    queuedBytes_ += bytes;
    queue_.push_back(std::move(chunk));
    cond_.notify_one();
}

void StreamRecorder::onMessage(const uint8_t* data, std::size_t size, int64_t timestampUs, bool keyFrame) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!running_ || data == nullptr || size == 0) {
        return;
    }
    const int64_t now = nowNs();
    ++messages_;
    arrivals_[arrivalHead_ % kArrivalRing] = Arrival{timestampUs, now, static_cast<uint32_t>(size), keyFrame};
    ++arrivalHead_;

    if (videoFull_) {
        return;
    }
    if (videoBytes_ + size > kMaxVideoBytes) {
        videoFull_ = true;
        if (Log::isInfo()) Log_i("stream recorder: video file limit reached, frames.csv continues");
        return;
    }
    videoBytes_ += size;
    Chunk video{Chunk::Video, std::vector<uint8_t>(data, data + size), std::string()};
    enqueue(std::move(video));
    char line[96];
    snprintf(line, sizeof(line), "%s,%u,%lld,%d\n", millis(now - startNs_).c_str(), static_cast<unsigned>(size),
             static_cast<long long>(timestampUs), keyFrame ? 1 : 0);
    enqueue(Chunk{Chunk::Index, std::vector<uint8_t>(), line});
}

void StreamRecorder::onShown(int64_t timestampUs) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!running_ || timestampUs <= 0) {
        return;
    }
    const int64_t now = nowNs();
    const uint32_t available = arrivalHead_ < kArrivalRing ? arrivalHead_ : kArrivalRing;
    for (uint32_t i = 0; i < available; ++i) {
        const Arrival& arrival = arrivals_[(arrivalHead_ - 1 - i) % kArrivalRing];
        if (arrival.timestampUs != timestampUs) {
            continue;
        }
        ++shown_;
        char line[160];
        snprintf(line, sizeof(line), "%llu,%lld,%s,%s,%s,%u,%d\n", static_cast<unsigned long long>(shown_),
                 static_cast<long long>(timestampUs), millis(arrival.arrivalNs - startNs_).c_str(),
                 millis(now - startNs_).c_str(), millis(now - arrival.arrivalNs).c_str(), arrival.bytes,
                 arrival.keyFrame ? 1 : 0);
        enqueue(Chunk{Chunk::Frame, std::vector<uint8_t>(), line});
        return;
    }
}

std::string StreamRecorder::describe() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!running_) {
        return status_;
    }
    char text[64];
    snprintf(text, sizeof(text), "rec %.1f MB %llu f%s", videoBytes_ / (1024.0 * 1024.0),
             static_cast<unsigned long long>(shown_), dropped_ > 0 ? " (drops)" : "");
    return text;
}

void StreamRecorder::run() {
    prctl(PR_SET_NAME, "ODA-Recorder", 0, 0, 0);
    auto lastFlush = std::chrono::steady_clock::now();
    std::unique_lock<std::mutex> lock(mutex_);
    while (true) {
        cond_.wait_for(lock, kFlushInterval, [this]() { return quit_ || !queue_.empty(); });
        std::deque<Chunk> chunks;
        chunks.swap(queue_);
        queuedBytes_ = 0;
        FILE* video = video_;
        FILE* index = index_;
        FILE* frames = frames_;
        const bool quit = quit_;
        lock.unlock();

        for (const Chunk& chunk : chunks) {
            switch (chunk.kind) {
                case Chunk::Video:
                    fwrite(chunk.data.data(), 1, chunk.data.size(), video);
                    break;
                case Chunk::Index:
                    fputs(chunk.text.c_str(), index);
                    break;
                case Chunk::Frame:
                    fputs(chunk.text.c_str(), frames);
                    break;
            }
        }
        const auto now = std::chrono::steady_clock::now();
        if (quit || now - lastFlush >= kFlushInterval) {
            // Written out every second: a stick pulled or the car switched
            // off loses at most that much.
            fflush(video);
            fflush(index);
            fflush(frames);
            lastFlush = now;
        }

        lock.lock();
        if (quit && queue_.empty()) {
            break;
        }
    }
}
