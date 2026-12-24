#include "VideoStats.h"
#include "StreamRecorder.h"
#include <Log.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <utility>
#include <vector>

#include <dirent.h>
#include <fcntl.h>
#include <sys/prctl.h>
#include <unistd.h>

namespace {

// " | name avg/max ms", milliseconds with one decimal, when there were events.
void appendTiming(char* text, std::size_t capacity, const char* name, uint32_t count, int64_t sumNs, int64_t maxNs) {
    if (count == 0) {
        return;
    }
    const std::size_t used = strlen(text);
    if (used >= capacity) {
        return;
    }
    const int64_t avgTenths = sumNs / count / 100000;
    const int64_t maxTenths = maxNs / 100000;
    snprintf(text + used, capacity - used, " | %s %d.%d/%d.%d ms", name,
             static_cast<int>(avgTenths / 10), static_cast<int>(avgTenths % 10),
             static_cast<int>(maxTenths / 10), static_cast<int>(maxTenths % 10));
}

// "CLK vde 250 bsev 250 sclk 120 avp.sclk 40 emc 400 avp.emc 100 MHz": the
// clocks of the Tegra's video decoder, from the kernel's debugfs, which this
// head unit mounts and, on its kernel, leaves readable to apps. The decoder's
// own library (libnvmmlite_video.so) raises and lowers them by how many
// picture buffers it has free: "vde" is the decoding hardware, "bsev" its
// bitstream engine, "sclk" what the AVP (the small processor that parses the
// stream) runs at and "avp.sclk" what the decoder asked for it, "emc" the
// memory and "avp.emc" the decoder's floor for it. "CLK n/a" when none can be
// read; a rate of 0 is a clock that is switched off.
std::string tegraClocks() {
    static const char* const kNames[] = {"vde", "bsev", "sclk", "avp.sclk", "emc", "avp.emc"};
    std::string line = "CLK";
    bool any = false;
    for (const char* name : kNames) {
        char path[96];
        snprintf(path, sizeof(path), "/sys/kernel/debug/clock/%s/rate", name);
        FILE* file = fopen(path, "r");
        if (file == nullptr) {
            continue;
        }
        unsigned long long rate = 0;
        const bool read = fscanf(file, "%llu", &rate) == 1;
        fclose(file);
        if (!read) {
            continue;
        }
        // Switched off (its state file says 0, or "off"): shown as 0.
        snprintf(path, sizeof(path), "/sys/kernel/debug/clock/%s/state", name);
        file = fopen(path, "r");
        if (file != nullptr) {
            char state[8] = "";
            if (fscanf(file, "%7s", state) == 1 && (strcmp(state, "0") == 0 || strcmp(state, "off") == 0)) {
                rate = 0;
            }
            fclose(file);
        }
        char text[48];
        snprintf(text, sizeof(text), " %s %llu", name, (rate + 500000ULL) / 1000000ULL);
        line += text;
        any = true;
    }
    return any ? line + " MHz" : line + " n/a";
}

using Clock = std::chrono::steady_clock;

int64_t nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
            Clock::now().time_since_epoch()).count();
}

// /proc and /sys files are tiny: a single read() returns all of them.
bool readFile(const char* path, char* buffer, size_t capacity) {
    const int fd = open(path, O_RDONLY);
    if (fd < 0) {
        return false;
    }
    const ssize_t length = read(fd, buffer, capacity - 1);
    close(fd);
    if (length <= 0) {
        return false;
    }
    buffer[length] = '\0';
    return true;
}

// Reads utime + stime (fields 14 and 15) and the thread name from a
// /proc/<pid>[/task/<tid>]/stat file. The name sits between the first '(' and
// the last ')' and may itself contain spaces or parentheses.
bool readTicks(const char* path, std::string* name, uint64_t* ticks) {
    char text[512];
    if (!readFile(path, text, sizeof(text))) {
        return false;
    }
    const char* open = strchr(text, '(');
    const char* close = strrchr(text, ')');
    if (open == nullptr || close == nullptr || close < open) {
        return false;
    }
    if (name != nullptr) {
        name->clear();
        for (const char* c = open + 1; c < close; ++c) {
            name->push_back(*c >= 0x20 && *c < 0x7f ? *c : '?');
        }
    }

    unsigned long long utime = 0;
    unsigned long long stime = 0;
    int field = 2;  // the first token after ')' is field 3 (state)
    for (const char* p = close + 1; *p != '\0';) {
        while (*p == ' ') {
            ++p;
        }
        if (*p == '\0') {
            break;
        }
        ++field;
        if (field == 14) {
            utime = strtoull(p, nullptr, 10);
        } else if (field == 15) {
            stime = strtoull(p, nullptr, 10);
            *ticks = utime + stime;
            return true;
        }
        while (*p != '\0' && *p != ' ') {
            ++p;
        }
    }
    return false;
}

// Samples CPU usage between two calls: whole system, this process, mediaserver
// (it hosts the OMX decoder), surfaceflinger and the busiest threads of this
// process. Percentages per process/thread are relative to one core.
class CpuSampler {
public:
    CpuSampler() {
        const long hz = sysconf(_SC_CLK_TCK);
        hz_ = hz > 0 ? hz : 100;
        findProcesses();
    }

    // Empty on the first call: there is nothing to compare against yet.
    std::string sample() {
        const Clock::time_point now = Clock::now();

        uint64_t total = 0;
        uint64_t idle = 0;
        const bool haveSystem = readSystem(&total, &idle);

        uint64_t self = 0;
        readTicks("/proc/self/stat", nullptr, &self);

        uint64_t media = 0;
        uint64_t flinger = 0;
        bool haveMedia = mediaPid_ > 0 && readProcess(mediaPid_, &media);
        bool haveFlinger = flingerPid_ > 0 && readProcess(flingerPid_, &flinger);
        if ((!haveMedia || !haveFlinger) && now - lastScan_ > std::chrono::seconds(30)) {
            // mediaserver restarts after a media crash; find the new process.
            findProcesses();
            haveMedia = mediaPid_ > 0 && readProcess(mediaPid_, &media);
            haveFlinger = flingerPid_ > 0 && readProcess(flingerPid_, &flinger);
            primedMedia_ = primedFlinger_ = false;
        }

        std::map<int, ThreadTicks> threads;
        readThreads(&threads);

        std::string line;
        if (primed_) {
            const double seconds = std::chrono::duration<double>(now - lastTime_).count();
            const double coreTicks = seconds * static_cast<double>(hz_);

            char buffer[256];
            int sysPercent = -1;
            if (haveSystem && total > lastTotal_) {
                const uint64_t totalDelta = total - lastTotal_;
                const uint64_t idleDelta = idle >= lastIdle_ ? idle - lastIdle_ : 0;
                sysPercent = static_cast<int>(100.0 * (totalDelta - std::min(idleDelta, totalDelta)) / totalDelta);
            }

            snprintf(buffer, sizeof(buffer), "CPU sys %s %ldx%s | app %d%%",
                     sysPercent >= 0 ? (std::to_string(sysPercent) + "%").c_str() : "-",
                     sysconf(_SC_NPROCESSORS_ONLN), currentFrequency().c_str(),
                     percent(self, lastSelf_, coreTicks));
            line = buffer;
            if (haveMedia && primedMedia_) {
                line += " media " + std::to_string(percent(media, lastMedia_, coreTicks)) + "%";
            }
            if (haveFlinger && primedFlinger_) {
                line += " sf " + std::to_string(percent(flinger, lastFlinger_, coreTicks)) + "%";
            }

            std::vector<std::pair<uint64_t, std::string>> busiest;
            for (const auto& entry : threads) {
                const auto previous = threads_.find(entry.first);
                if (previous != threads_.end() && entry.second.ticks > previous->second.ticks) {
                    busiest.emplace_back(entry.second.ticks - previous->second.ticks, entry.second.name);
                }
            }
            std::sort(busiest.begin(), busiest.end(),
                      [](const std::pair<uint64_t, std::string>& a, const std::pair<uint64_t, std::string>& b) {
                          return a.first > b.first;
                      });
            if (!busiest.empty()) {
                line += " |";
            }
            for (size_t i = 0; i < busiest.size() && i < 3; ++i) {
                line += " " + busiest[i].second + " " +
                        std::to_string(static_cast<int>(100.0 * busiest[i].first / coreTicks + 0.5)) + "%";
            }
        }

        primed_ = true;
        lastTime_ = now;
        lastTotal_ = total;
        lastIdle_ = idle;
        lastSelf_ = self;
        if (haveMedia) {
            lastMedia_ = media;
            primedMedia_ = true;
        }
        if (haveFlinger) {
            lastFlinger_ = flinger;
            primedFlinger_ = true;
        }
        threads_.swap(threads);
        return line;
    }

private:
    struct ThreadTicks {
        std::string name;
        uint64_t ticks;
    };

    static int percent(uint64_t now, uint64_t before, double coreTicks) {
        if (coreTicks <= 0 || now < before) {
            return 0;
        }
        return static_cast<int>(100.0 * static_cast<double>(now - before) / coreTicks + 0.5);
    }

    static bool readSystem(uint64_t* total, uint64_t* idle) {
        char text[512];
        if (!readFile("/proc/stat", text, sizeof(text)) || strncmp(text, "cpu ", 4) != 0) {
            return false;
        }
        // user nice system idle iowait irq softirq steal
        unsigned long long values[8] = {};
        char* p = text + 4;
        for (int i = 0; i < 8; ++i) {
            char* end = nullptr;
            values[i] = strtoull(p, &end, 10);
            if (end == p) {
                break;
            }
            p = end;
        }
        *total = 0;
        for (unsigned long long value : values) {
            *total += value;
        }
        *idle = values[3] + values[4];
        return true;
    }

    static bool readProcess(int pid, uint64_t* ticks) {
        char path[64];
        snprintf(path, sizeof(path), "/proc/%d/stat", pid);
        return readTicks(path, nullptr, ticks);
    }

    static void readThreads(std::map<int, ThreadTicks>* threads) {
        DIR* dir = opendir("/proc/self/task");
        if (dir == nullptr) {
            return;
        }
        while (dirent* entry = readdir(dir)) {
            const int tid = atoi(entry->d_name);
            if (tid <= 0) {
                continue;
            }
            char path[64];
            snprintf(path, sizeof(path), "/proc/self/task/%d/stat", tid);
            ThreadTicks thread;
            if (readTicks(path, &thread.name, &thread.ticks)) {
                (*threads)[tid] = thread;
            }
        }
        closedir(dir);
    }

    static std::string currentFrequency() {
        char text[32];
        if (!readFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", text, sizeof(text))) {
            return "?MHz";
        }
        return std::to_string(strtoul(text, nullptr, 10) / 1000) + "MHz";
    }

    void findProcesses() {
        lastScan_ = Clock::now();
        mediaPid_ = -1;
        flingerPid_ = -1;
        DIR* dir = opendir("/proc");
        if (dir == nullptr) {
            return;
        }
        while (dirent* entry = readdir(dir)) {
            const int pid = atoi(entry->d_name);
            if (pid <= 0) {
                continue;
            }
            char path[64];
            char command[128];
            snprintf(path, sizeof(path), "/proc/%d/cmdline", pid);
            if (!readFile(path, command, sizeof(command))) {
                continue;
            }
            const char* base = strrchr(command, '/');
            base = base == nullptr ? command : base + 1;
            if (strcmp(base, "mediaserver") == 0) {
                mediaPid_ = pid;
            } else if (strcmp(base, "surfaceflinger") == 0) {
                flingerPid_ = pid;
            }
            if (mediaPid_ > 0 && flingerPid_ > 0) {
                break;
            }
        }
        closedir(dir);
    }

    long hz_ = 100;
    bool primed_ = false;
    bool primedMedia_ = false;
    bool primedFlinger_ = false;
    Clock::time_point lastTime_;
    Clock::time_point lastScan_;
    uint64_t lastTotal_ = 0;
    uint64_t lastIdle_ = 0;
    uint64_t lastSelf_ = 0;
    uint64_t lastMedia_ = 0;
    uint64_t lastFlinger_ = 0;
    int mediaPid_ = -1;
    int flingerPid_ = -1;
    std::map<int, ThreadTicks> threads_;
};

std::string formatRate(double value) {
    char buffer[16];
    snprintf(buffer, sizeof(buffer), "%.1f", value);
    return buffer;
}

} // namespace

// Out-of-line definitions: the NDK build is C++14, where these are not
// implicitly inline and binding them to a reference needs a definition.
constexpr uint32_t VideoStats::kArrivalRing;
constexpr int VideoStats::kReportIntervalMs;

VideoStats& VideoStats::instance() {
    static VideoStats stats;
    return stats;
}

void VideoStats::start() {
    std::lock_guard<std::mutex> threadLock(threadMutex_);
    if (thread_.joinable()) {
        return;
    }
    {
        std::lock_guard<std::mutex> lock(mutex_);
        resetLocked();
    }
    {
        std::lock_guard<std::mutex> lock(reportMutex_);
        lastReport_.clear();
    }
    quit_ = false;
    enabled_.store(true, std::memory_order_relaxed);
    thread_ = std::thread(&VideoStats::run, this);
    if (Log::isInfo()) Log_i("video statistics started");
}

void VideoStats::stop() {
    std::unique_lock<std::mutex> threadLock(threadMutex_);
    if (!thread_.joinable()) {
        return;
    }
    enabled_.store(false, std::memory_order_relaxed);
    quit_ = true;
    wakeup_.notify_all();
    std::thread thread = std::move(thread_);
    threadLock.unlock();
    thread.join();

    std::lock_guard<std::mutex> lock(reportMutex_);
    lastReport_.clear();
    if (Log::isInfo()) Log_i("video statistics stopped");
}

void VideoStats::resetLocked() {
    window_ = Window();
    lastArrivalNs_ = 0;
    lastShowNs_ = 0;
    lastShowPts_ = 0;
    for (Arrival& arrival : arrivals_) {
        arrival = Arrival{0, 0};
    }
    arrivalHead_ = 0;
    offsetMinCurUs_ = 0;
    offsetMinPrevUs_ = 0;
    offsetBucketStartNs_ = 0;
    lastStampUs_ = 0;
    lastStampArrivalNs_ = 0;
    queueLength_ = 0;
    fedHead_ = 0;
    fedTail_ = 0;
    fedTotal_ = 0;
    decodedTotal_ = 0;
    droppedTotal_ = 0;
    keyFrames_ = 0;
    lastKeyFrameBytes_ = 0;
    pushTotal_ = 0;
    parkTotal_ = 0;
    streamSummary_.clear();
    outputSummary_.clear();
}

void VideoStats::setDecoderSummary(const std::string& summary) {
    std::lock_guard<std::mutex> lock(mutex_);
    decoderSummary_ = summary;
}

void VideoStats::setStreamSummary(const std::string& summary) {
    std::lock_guard<std::mutex> lock(mutex_);
    streamSummary_ = summary;
}

void VideoStats::setOutputSummary(const std::string& summary) {
    std::lock_guard<std::mutex> lock(mutex_);
    outputSummary_ = summary;
}

void VideoStats::onKeyFrame(size_t bytes) {
    if (!enabled()) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    ++keyFrames_;
    lastKeyFrameBytes_ = bytes;
}

void VideoStats::onSliceQp(int kind, int qp) {
    if (!enabled() || kind < 0 || kind > 2 || qp < 0 || qp > 51) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    ++window_.qpCount[kind];
    window_.qpSum[kind] += static_cast<uint32_t>(qp);
}

void VideoStats::onPush() {
    if (!enabled()) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    ++pushTotal_;
}

void VideoStats::onPark() {
    if (!enabled()) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    ++parkTotal_;
}

void VideoStats::onRelease(int64_t ns) {
    if (!enabled()) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    ++window_.releaseCount;
    window_.releaseSumNs += ns;
    window_.releaseMaxNs = std::max(window_.releaseMaxNs, ns);
}

void VideoStats::onDecodeTime(int64_t ns) {
    if (!enabled()) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    ++window_.decodeCount;
    window_.decodeSumNs += ns;
    window_.decodeMaxNs = std::max(window_.decodeMaxNs, ns);
}

void VideoStats::onDrawTime(int64_t ns) {
    if (!enabled()) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    ++window_.drawCount;
    window_.drawSumNs += ns;
    window_.drawMaxNs = std::max(window_.drawMaxNs, ns);
}

void VideoStats::onReceived(size_t bytes, int64_t timestampUs) {
    if (!enabled()) {
        return;
    }
    const int64_t now = nowNs();
    std::lock_guard<std::mutex> lock(mutex_);
    ++window_.rxFrames;
    window_.rxBytes += bytes;
    if (lastArrivalNs_ != 0) {
        if (now - lastArrivalNs_ > 50000000) ++window_.rxGaps;
        window_.maxGapNs = std::max(window_.maxGapNs, now - lastArrivalNs_);
    }
    lastArrivalNs_ = now;
    // Codec configuration arrives without a timestamp and never reaches the screen.
    if (timestampUs > 0) {
        arrivals_[arrivalHead_ % kArrivalRing] = Arrival{timestampUs, now};
        ++arrivalHead_;
    }
    // Upstream delay: arrival minus the sender's timestamp, against its
    // minimum over the last 15-30 s (sliding, so a slow drift between the two
    // clocks does not pile up). It grows when the box or the USB link holds
    // frames back. A timestamp that does not move on (a repeated frame) says
    // nothing about the delay.
    if (timestampUs > 0 && timestampUs > lastStampUs_) {
        const int64_t offsetUs = now / 1000 - timestampUs;
        if (offsetBucketStartNs_ == 0 || now - offsetBucketStartNs_ > kOffsetBucketNs) {
            offsetMinPrevUs_ = offsetBucketStartNs_ == 0 ? offsetUs : offsetMinCurUs_;
            offsetMinCurUs_ = offsetUs;
            offsetBucketStartNs_ = now;
        }
        offsetMinCurUs_ = std::min(offsetMinCurUs_, offsetUs);
        const int64_t upUs = offsetUs - std::min(offsetMinCurUs_, offsetMinPrevUs_);
        ++window_.upCount;
        window_.upSumUs += upUs;
        window_.upMaxUs = std::max(window_.upMaxUs, upUs);
        if (lastStampUs_ > 0) {
            if (timestampUs - lastStampUs_ > 50000) ++window_.senderGaps;
            window_.stampSpanUs += timestampUs - lastStampUs_;
            window_.arrivalSpanUs += (now - lastStampArrivalNs_) / 1000;
        }
        lastStampUs_ = timestampUs;
        lastStampArrivalNs_ = now;
    }
}

void VideoStats::onQueueLength(size_t length) {
    if (!enabled()) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    queueLength_ = length;
    window_.maxQueue = std::max(window_.maxQueue, length);
}

void VideoStats::onDropped(size_t count) {
    if (!enabled() || count == 0) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    window_.dropped += static_cast<uint32_t>(count);
    droppedTotal_ += count;
}

void VideoStats::onFed(bool hasSlice) {
    if (!enabled() || !hasSlice) {
        return;
    }
    const int64_t now = nowNs();
    std::lock_guard<std::mutex> lock(mutex_);
    if (fedTotal_ <= decodedTotal_) {
        // Nothing with the decoder: whatever is left in the list never came out.
        fedTail_ = fedHead_;
    }
    if (fedHead_ - fedTail_ >= kFedRing) {
        ++fedTail_;
    }
    fedAtNs_[fedHead_++ % kFedRing] = now;
    ++window_.fedFrames;
    ++fedTotal_;
    const int64_t depth = static_cast<int64_t>(fedTotal_) - static_cast<int64_t>(decodedTotal_);
    window_.maxDecoderDepth = std::max(window_.maxDecoderDepth, depth);
    benchMaxDepth_ = std::max(benchMaxDepth_, depth);
}

void VideoStats::onDecoded() {
    if (!enabled()) {
        return;
    }
    const int64_t now = nowNs();
    std::lock_guard<std::mutex> lock(mutex_);
    ++window_.decodedFrames;
    ++decodedTotal_;
    if (fedTail_ != fedHead_) {
        // The hardware decoder gives pictures back in the order it took the
        // frames: this one is the oldest still with it. (The software
        // decoder times itself, onDecodeTime, and never calls onFed.)
        const int64_t spent = now - fedAtNs_[fedTail_++ % kFedRing];
        ++window_.decodeCount;
        window_.decodeSumNs += spent;
        window_.decodeMaxNs = std::max(window_.decodeMaxNs, spent);
    }
}

void VideoStats::benchReset() {
    std::lock_guard<std::mutex> lock(mutex_);
    benchLatenciesMs_.clear();
    benchShown_ = 0;
    benchMaxDepth_ = 0;
}

std::string VideoStats::benchResult() {
    std::vector<float> latencies;
    uint64_t shown;
    int64_t maxDepth;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        latencies = benchLatenciesMs_;
        shown = benchShown_;
        maxDepth = benchMaxDepth_;
    }
    char text[160];
    if (latencies.empty()) {
        snprintf(text, sizeof(text), "shown %llu | lat - | in decoder max %d",
                 static_cast<unsigned long long>(shown), static_cast<int>(maxDepth));
        return text;
    }
    std::sort(latencies.begin(), latencies.end());
    double sum = 0;
    for (float value : latencies) {
        sum += value;
    }
    const auto at = [&latencies](double q) {
        return latencies[std::min(latencies.size() - 1, static_cast<std::size_t>(q * (latencies.size() - 1) + 0.5))];
    };
    snprintf(text, sizeof(text), "shown %llu | lat avg %.0f p50 %.0f p95 %.0f max %.0f ms | in decoder max %d",
             static_cast<unsigned long long>(shown), sum / latencies.size(), at(0.5), at(0.95),
             latencies.back(), static_cast<int>(maxDepth));
    return text;
}

void VideoStats::onRendered(int64_t timestampUs, int64_t pacedUs) {
    if (!enabled()) {
        return;
    }
    const int64_t now = nowNs();
    std::lock_guard<std::mutex> lock(mutex_);
    if (lastShowNs_ && now - lastShowNs_ > 50000000) ++window_.showGaps;
    if (lastShowNs_) window_.motion.record(lastShowPts_, timestampUs, (now - lastShowNs_) / 1000);
    lastShowPts_ = timestampUs;
    lastShowNs_ = now;
    if (pacedUs > 0) {
        ++window_.paced;
        window_.paceMaxUs = std::max(window_.paceMaxUs, pacedUs);
    }
    ++window_.shownFrames;
    ++benchShown_;
    if (timestampUs <= 0) {
        return;
    }
    const uint32_t available = arrivalHead_ < kArrivalRing ? arrivalHead_ : kArrivalRing;
    for (uint32_t i = 0; i < available; ++i) {
        const Arrival& arrival = arrivals_[(arrivalHead_ - 1 - i) % kArrivalRing];
        if (arrival.timestampUs == timestampUs) {
            const int64_t latency = now - arrival.arrivalNs;
            if (benchLatenciesMs_.size() < 100000) {
                benchLatenciesMs_.push_back(static_cast<float>(latency / 1e6));
            }
            ++window_.latencyCount;
            window_.latencySumNs += latency;
            window_.latencyMaxNs = std::max(window_.latencyMaxNs, latency);
            break;
        }
    }
}

std::string VideoStats::lastReport() {
    std::lock_guard<std::mutex> lock(reportMutex_);
    return lastReport_;
}

void VideoStats::run() {
    prctl(PR_SET_NAME, "ODA-Stats", 0, 0, 0);

    CpuSampler cpu;
    cpu.sample();
    Clock::time_point windowStart = Clock::now();

    std::unique_lock<std::mutex> threadLock(threadMutex_);
    while (!quit_) {
        wakeup_.wait_for(threadLock, std::chrono::milliseconds(kReportIntervalMs), [this] { return quit_; });
        if (quit_) {
            break;
        }
        threadLock.unlock();

        const Clock::time_point now = Clock::now();
        const double seconds = std::max(0.001, std::chrono::duration<double>(now - windowStart).count());
        windowStart = now;

        Window window;
        size_t queueLength;
        int64_t decoderDepth;
        uint64_t droppedTotal;
        uint64_t keyFrames;
        size_t lastKeyFrameBytes;
        uint64_t pushTotal;
        uint64_t parkTotal;
        std::string summary;
        std::string stream;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            window = window_;
            queueLength = queueLength_;
            decoderDepth = std::max<int64_t>(0, static_cast<int64_t>(fedTotal_) - static_cast<int64_t>(decodedTotal_));
            droppedTotal = droppedTotal_;
            keyFrames = keyFrames_;
            lastKeyFrameBytes = lastKeyFrameBytes_;
            pushTotal = pushTotal_;
            parkTotal = parkTotal_;
            summary = decoderSummary_;
            if (!outputSummary_.empty()) {
                summary += (summary.empty() ? "" : " | ") + outputSummary_;
            }
            stream = streamSummary_;
            // A frame that has been waiting since the last arrival is a gap too:
            // it is what a frozen picture looks like.
            if (lastArrivalNs_ != 0) {
                window.maxGapNs = std::max(window.maxGapNs, nowNs() - lastArrivalNs_);
            }
            window_ = Window();
            window_.maxQueue = queueLength;
            window_.maxDecoderDepth = decoderDepth;
        }

        char line1[200];
        snprintf(line1, sizeof(line1), "RX %s fps %u kb/s gap %d ms | IN %s | OUT %s | SHOW %s",
                 formatRate(window.rxFrames / seconds).c_str(),
                 static_cast<unsigned>(window.rxBytes * 8 / 1000 / seconds),
                 static_cast<int>(window.maxGapNs / 1000000),
                 formatRate(window.fedFrames / seconds).c_str(),
                 formatRate(window.decodedFrames / seconds).c_str(),
                 formatRate(window.shownFrames / seconds).c_str());
        if (window.upCount > 0) {
            // Shown only when the sender's timestamps run at our pace, that
            // is when they really are microseconds of a steady clock.
            const double pace = window.arrivalSpanUs > 0
                ? static_cast<double>(window.stampSpanUs) / static_cast<double>(window.arrivalSpanUs) : 1.0;
            const std::size_t used = strlen(line1);
            if (pace > 0.8 && pace < 1.25) {
                snprintf(line1 + used, sizeof(line1) - used, " | up %d/%d ms",
                         static_cast<int>(window.upSumUs / window.upCount / 1000),
                         static_cast<int>(window.upMaxUs / 1000));
            } else {
                snprintf(line1 + used, sizeof(line1) - used, " | up ?");
            }
        }

        char latency[64];
        if (window.latencyCount > 0) {
            snprintf(latency, sizeof(latency), "LAT avg %d max %d ms",
                     static_cast<int>(window.latencySumNs / window.latencyCount / 1000000),
                     static_cast<int>(window.latencyMaxNs / 1000000));
        } else {
            snprintf(latency, sizeof(latency), "LAT -");
        }
        // Time the output thread waited to hand a frame back to OMXCodec, in
        // milliseconds with one decimal: about 0 when nothing holds the codec's
        // lock, about one frame interval when a callback waits in read().
        // "dec": how long a frame was with the decoder, from OMXCodec taking
        // it from OMXSource to the picture coming back (the copy, two binder
        // calls and the decoding itself); what is left of LAT was spent
        // waiting to be taken, and showing.
        char release[96] = "";
        appendTiming(release, sizeof(release), "rel", window.releaseCount, window.releaseSumNs, window.releaseMaxNs);
        appendTiming(release, sizeof(release), "dec", window.decodeCount, window.decodeSumNs, window.decodeMaxNs);
        appendTiming(release, sizeof(release), "draw", window.drawCount, window.drawSumNs, window.drawMaxNs);
        char line2[288];
        snprintf(line2, sizeof(line2), "%s | in decoder %d (max %d)%s | queue %u (max %u) | drop %u (tot %llu)",
                 latency,
                 static_cast<int>(decoderDepth), static_cast<int>(window.maxDecoderDepth),
                 release,
                 static_cast<unsigned>(queueLength), static_cast<unsigned>(window.maxQueue),
                 window.dropped, static_cast<unsigned long long>(droppedTotal));

        // Separate sender cadence from delivery and presentation. Counts
        // span report boundaries and measure submissions, not panel vsync.
        char cadence[128];
        snprintf(cadence, sizeof(cadence), "gaps >50 ms pts/rx/show %u/%u/%u | paced %u max %.1f ms",
                 window.senderGaps, window.rxGaps, window.showGaps, window.paced, window.paceMaxUs / 1000.0);
        std::string report = line1;
        report += "\n";
        report += line2;
        report += "\n";
        report += cadence;
        auto& motion = window.motion;
        if (motion.count) {
            motion.sort();
            char detail[144];
            snprintf(detail, sizeof(detail), "\n30 Hz show n=%u p50/95/99 %.1f/%.1f/%.1f max %.1f ms >50ms %u",
                     motion.count, motion.percentile(50) / 1000.0, motion.percentile(95) / 1000.0,
                     motion.percentile(99) / 1000.0, motion.worst / 1000.0, motion.late);
            report += detail;
        }
        const std::string cpuLine = cpu.sample();
        if (!cpuLine.empty()) {
            report += "\n" + cpuLine;
        }
        const std::string clockLine = tegraClocks();
        if (!clockLine.empty()) {
            report += "\n" + clockLine;
        }
        if (!summary.empty()) {
            report += "\n" + summary;
        }
        char keyFrameText[48];
        snprintf(keyFrameText, sizeof(keyFrameText), " | IDR %llu last %u KB",
                 static_cast<unsigned long long>(keyFrames),
                 static_cast<unsigned>((lastKeyFrameBytes + 512) / 1024));
        std::string streamLine = (stream.empty() ? std::string("SPS -") : stream) + keyFrameText;
        // Average slice QP of the window per picture type: under 28 clean,
        // over 36 blocky, 45-51 very poor.
        static const char kQpNames[] = {'I', 'P', 'B'};
        for (int kind = 0; kind < 3; ++kind) {
            if (window.qpCount[kind] > 0) {
                char qpText[24];
                snprintf(qpText, sizeof(qpText), "%s%c %u", streamLine.find(" | QP ") == std::string::npos ? " | QP " : " ",
                         kQpNames[kind], (window.qpSum[kind] + window.qpCount[kind] / 2) / window.qpCount[kind]);
                streamLine += qpText;
            }
        }
        char extra[48];
        if (pushTotal > 0) {
            snprintf(extra, sizeof(extra), " | push %llu", static_cast<unsigned long long>(pushTotal));
            streamLine += extra;
        }
        if (parkTotal > 0) {
            snprintf(extra, sizeof(extra), " | park %llu", static_cast<unsigned long long>(parkTotal));
            streamLine += extra;
        }
        const std::string recording = StreamRecorder::instance().describe();
        if (!recording.empty()) {
            streamLine += " | " + recording;
        }
        report += "\n" + streamLine;

        if (Log::isInfo()) {
            // One logcat line per report, easy to grep for "RX ".
            std::string logLine;
            for (char c : report) {
                if (c == '\n') {
                    logLine += " || ";
                } else {
                    logLine += c;
                }
            }
            Log_i("%s", logLine.c_str());
        }

        {
            std::lock_guard<std::mutex> lock(reportMutex_);
            lastReport_ = report;
        }

        threadLock.lock();
    }
}
