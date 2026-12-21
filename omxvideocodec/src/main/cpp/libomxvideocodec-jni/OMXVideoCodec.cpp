#include "OMXVideoCodec.h"
#include "GlesYuvRenderer.h"
#include "H264NalParser.h"
#include "SoftwareVideoDecoder.h"
#include "SoftwareLoadMonitor.h"
#include "StreamRecorder.h"
#include "SpsPatcher.h"
#include "VideoStats.h"
#include <Log.h>

#include <unistd.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <cinttypes>
#include <chrono>
#include <mutex>
#include <sstream>
#include <iomanip>

namespace {

// ANDROID_PRIORITY_URGENT_DISPLAY: the decoder thread waits most of the time,
// but when a frame is ready it should not queue behind ordinary app threads.
constexpr int kDecoderThreadPriority = -8;

} // namespace

OMXVideoCodec::OMXVideoCodec()
    : omxSource_(nullptr)
    , omxDecoder_(nullptr)
    , fps_(0)
    , decoderThreadInitialized_(false)
    , decoderThreadQuitFlag_(false)
    , statsStarted_(false)
    , initStatus_(NO_INIT){
}

OMXVideoCodec::~OMXVideoCodec() {
    if (Log::isVerbose()) Log_v("destructor");

    if (Log::isDebug()) Log_d("delete decoder");
    delete omxDecoder_;
    omxDecoder_ = nullptr;

    omxSource_ = nullptr;
    sourceRef_.clear();
}

status_t OMXVideoCodec::init(int fps, const DecoderOptions& options){
    fps_ = fps;
    options_ = options;
    options_.pace30 = options.pace30 && fps == 30;
    if (Log::isInfo()) Log_i("FPS %d", fps_);

    if (options_.stats) {
        VideoStats::instance().start();
        statsStarted_ = true;
    }
    StreamRecorder::instance().start();

    // Create decoder thread and wait until ready
    if (Log::isInfo()) Log_i("start omxDecoderThread");

    omxDecoderThread_ = std::thread(&OMXVideoCodec::init_omxDecoderThread, this);

    std::unique_lock<std::mutex> codeclock(codecMutex_);
    while (!decoderThreadInitialized_){
        omxDecoderCond_.wait(codeclock);
    }
    codeclock.unlock();
    if (Log::isInfo()) Log_i("omxDecoderThread ready");

    return initStatus_;
}

void OMXVideoCodec::shutdown(){
    if (decoderThreadInitialized_) {
        if (Log::isInfo()) Log_i("Waiting for app thread to finish...");

        if (Log::isDebug()) Log_d("Stopping omxDecoderThread");
        decoderThreadQuitFlag_ = true;

        if (Log::isDebug()) Log_d("Stop omxSource");
        omxSource_->stop();

        if (omxDecoderThread_.joinable()){
            if (Log::isDebug()) Log_d("joining decoder thread");
            omxDecoderThread_.join();
        }

        if (Log::isDebug()) Log_d("release native window");
        ANativeWindow_release(nativeWindow_.get());
    }

    StreamRecorder::instance().stop();

    if (statsStarted_) {
        VideoStats::instance().stop();
        statsStarted_ = false;
    }

    if (Log::isInfo()) Log_i("all done");
}

void OMXVideoCodec::init_omxDecoderThread() {
    prctl(PR_SET_NAME, "ODA-OMXDecoder", 0, 0, 0);
    if (Log::isInfo()) Log_i("omxDecoderThread begins");
    if (setpriority(PRIO_PROCESS, gettid(), kDecoderThreadPriority) != 0 && Log::isInfo()) {
        Log_i("could not raise the decoder thread priority");
    }

    // The idle push only matters to OMXCodec, which reads inside its callbacks.
    omxSource_ = new OMXSource(screenSize_.width, screenSize_.height, fps_, options_.legacyDrop,
                               options_.idlePush && !options_.software);
    sourceRef_ = omxSource_;

    if (Log::isDebug()) Log_d("Created OMXSource %p", omxSource_);

    if (options_.software) {
        runSoftwareDecoder();
        return;
    }

    omxDecoder_ = new OMXDecoder();
    omxDecoder_->setNativeWindow(nativeWindow_);
    omxDecoder_->setSource(omxSource_);
    const status_t initStatus = omxDecoder_->init(options_);

    std::string summary = omxDecoder_->summary();
    summary += std::string(" | push ") + (options_.idlePush ? "on" : "off");
    summary += commonSummary();
    if (Log::isInfo()) Log_i("decoder options: %s", summary.c_str());
    VideoStats::instance().setDecoderSummary(summary);

    signalInitialized(initStatus);

    if (initStatus != OK) {
        // Nothing to drive: calling read() on a decoder that never started only
        // spins on an error. Frames keep being dropped by OMXSource's limits.
        Log_e("decoder init failed (%d), no video will be shown", initStatus);
    }

    while (initStatus == OK && !decoderThreadQuitFlag_) {
        status_t ret = omxDecoder_->read();
        if (Log::isVerbose()) Log_v("omxDecoder_ read ret = %d", ret);
        if (ret != OK && ret != INFO_FORMAT_CHANGED && ret != TIMED_OUT) {
            // A codec in its error state answers immediately: do not burn a core.
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
        }
    }

    if (Log::isInfo()) Log_i("omxDecoderThread ends");

    if (Log::isDebug()) Log_d("Stop omxDecoder");
    omxDecoder_->stop();
}

std::string OMXVideoCodec::commonSummary() const {
    std::string summary;
    summary += std::string(" | legacy-drop ") + (options_.legacyDrop ? "on" : "off");
    summary += std::string(" | sps-patch ") + (options_.spsLowLatency ? (options_.spsLevel31 ? "on+level" : "on") : "off");
    summary += " | fps req " + std::to_string(fps_);
    return summary;
}

void OMXVideoCodec::signalInitialized(status_t status) {
    std::unique_lock<std::mutex> codeclock(codecMutex_);
    initStatus_ = status;
    decoderThreadInitialized_ = true;
    codeclock.unlock();
    omxDecoderCond_.notify_one();
}

std::atomic<bool> OMXVideoCodec::sSoftwareOverload_{false};

namespace {
std::mutex gOverloadReasonMutex;
std::string gOverloadReason;
}

std::string OMXVideoCodec::softwareOverloadReason() {
    std::lock_guard<std::mutex> lock(gOverloadReasonMutex);
    return gOverloadReason;
}

void OMXVideoCodec::setSoftwareOverloadReason(const std::string& reason) {
    std::lock_guard<std::mutex> lock(gOverloadReasonMutex);
    gOverloadReason = reason;
}

void OMXVideoCodec::runSoftwareDecoder() {
    SoftwareVideoDecoder decoder;
    GlesYuvRenderer renderer;
    renderer.setDither(options_.dither);
    sSoftwareOverload_.store(false);
    std::string error;
    status_t status = OK;
    std::string summary;
    if (!decoder.init(&error)) {
        status = NO_INIT;
        summary = "software: decoder failed (" + error + ")";
    } else if (!renderer.init(nativeWindow_.get(), &error)) {
        status = NO_INIT;
        summary = "software: GLES2 failed (" + error + ")";
    } else {
        summary = "software " + decoder.version() + " + GLES2 " + std::to_string(renderer.surfaceWidth())
                  + "x" + std::to_string(renderer.surfaceHeight());
    }
    summary += commonSummary();
    if (Log::isInfo()) Log_i("decoder options: %s (%s)", summary.c_str(), renderer.renderer().c_str());
    VideoStats::instance().setDecoderSummary(summary);

    signalInitialized(status);
    if (status != OK) {
        Log_e("software decoder init failed, no video will be shown");
        return;
    }

    omxSource_->start(nullptr);
    uint64_t lastErrors = 0;
    int describedWidth = 0;
    int describedHeight = 0;
    SoftwareLoadMonitor load;
    while (!decoderThreadQuitFlag_) {
        MediaBuffer* buffer = nullptr;
        if (omxSource_->read(&buffer, nullptr) != OK || buffer == nullptr) {
            break; // end of stream: OMXSource was stopped
        }
        // The backlog right after taking this frame: what the load monitor judges.
        const std::size_t queued = omxSource_->queuedFrames();
        int64_t timestamp = 0;
        buffer->meta_data()->findInt64(kKeyTime, &timestamp);
        const auto* data = static_cast<const uint8_t*>(buffer->data()) + buffer->range_offset();
        const std::size_t size = buffer->range_length();

        SoftwareVideoDecoder::Frame frame;
        const auto decodeStart = std::chrono::steady_clock::now();
        const bool decoded = size > 0 && decoder.decode(data, size, &frame);
        const auto decodeEnd = std::chrono::steady_clock::now();
        buffer->release();
        if (size > 0) {
            VideoStats::instance().onDecodeTime(
                    std::chrono::duration_cast<std::chrono::nanoseconds>(decodeEnd - decodeStart).count());
        }
        int64_t drawNs = 0;
        if (decoded) {
            if (frame.width != describedWidth || frame.height != describedHeight) {
                describedWidth = frame.width;
                describedHeight = frame.height;
                char text[96];
                snprintf(text, sizeof(text), "out %dx%d stride %d/%d egl %s%s", frame.width, frame.height,
                         frame.strideY, frame.strideC, renderer.depthName(), renderer.ditherName());
                VideoStats::instance().setOutputSummary(text);
            }
            VideoStats::instance().onDecoded();
            const bool drawn = renderer.draw(frame.planes[0], frame.planes[1], frame.planes[2], frame.width,
                                             frame.height, frame.strideY, frame.strideC);
            drawNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
                    std::chrono::steady_clock::now() - decodeEnd).count();
            if (drawn) {
                VideoStats::instance().onRendered(timestamp);
                StreamRecorder::instance().onShown(timestamp);
                VideoStats::instance().onDrawTime(drawNs);
            }
        }
        const int64_t nowNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now().time_since_epoch()).count();
        if (load.update(queued, omxSource_->backlogFlushes(), drawNs, nowNs)) {
            Log_w("software video: the processor does not keep up (%s, for %d s): asking for the Nvidia decoder",
                  load.report().c_str(),
                  static_cast<int>(SoftwareLoadMonitor::kWindows * SoftwareLoadMonitor::kWindowNs / 1000000000LL));
            setSoftwareOverloadReason(load.report());
            sSoftwareOverload_.store(true);
        }
        if (decoder.errors() != lastErrors && Log::isInfo()) {
            lastErrors = decoder.errors();
            Log_i("software video: %llu damaged pictures concealed so far",
                  static_cast<unsigned long long>(lastErrors));
        }
    }

    renderer.release();
    decoder.release();
    if (Log::isInfo()) Log_i("software decoder ends");
}

void OMXVideoCodec::setNativeWindow(ANativeWindow* nativeWindow, int width, int height){
    if (Log::isDebug()) Log_d("set native window size w: %d, h: %d", width, height);
    nativeWindow_ = nativeWindow;
    screenSize_.width = width;
    screenSize_.height = height;
}

void OMXVideoCodec::setSps(common::DataConstBuffer &b){
    if (Log::isDebug()) Log_d("sps packet len %d", b.size);
    omxSource_->getFormat()->setData(kKeyAVCC, kTypeAVCC, b.cdata, b.size);
}

OMXSource::Pointer OMXVideoCodec::source() {
    return omxSource_;
}

OMXDecoder::Pointer OMXVideoCodec::decoder() {
    return omxDecoder_;
}

void OMXVideoCodec::queueBuffer(common::DataConstBuffer& buffer, int64_t timestamp) {
    if (decoderThreadQuitFlag_){
        if(Log::isVerbose()) Log_v("decoder is stopping, return");
        return;
    }
    // OMXCodec aborts the whole app on a negative time (CHECK in the
    // firmware's OMXCodec). Android Auto sends an unsigned 64-bit value: drop
    // the top bit, which keeps every timestamp distinct.
    if (timestamp < 0) {
        timestamp &= 0x7fffffffffffffffLL;
    }

    VideoStats::instance().onReceived(buffer.size, timestamp);

    const auto* data = static_cast<const uint8_t*>(buffer.cdata);
    std::size_t size = buffer.size;
    const auto nalUnits = h264::inspectNalUnits(data, size);
    StreamRecorder::instance().onMessage(data, size, timestamp, nalUnits.hasIdr);
    if (VideoStats::instance().enabled()) {
        h264::SliceQpReader::Slice slice;
        if (qpReader_.onAccessUnit(data, size, &slice)) {
            VideoStats::instance().onSliceQp(slice.kind, slice.qp);
        }
    }
    // Parameter sets come once per session (and with some encoders before
    // every keyframe), so the rewrite costs nothing on ordinary frames.
    std::vector<uint8_t> patched;
    if (nalUnits.hasSps && rewriteSps(data, size, &patched)) {
        data = patched.data();
        size = patched.size();
    }

    auto* mBuffer = new MediaBuffer(size);
    if (Log::isVerbose()) Log_v("create buffer %p", mBuffer);
    memcpy(mBuffer->data(), data, size);
    mBuffer->set_range(0, size);
    mBuffer->meta_data()->clear();
    mBuffer->meta_data()->setInt64(kKeyTime, timestamp);

    // The SPS rewrite changes parameter values only. Reuse the NAL types
    // already inspected above rather than parsing the buffer under the queue lock.
    source()->queueBuffer(mBuffer, nalUnits);
}

bool OMXVideoCodec::rewriteSps(const uint8_t* data, std::size_t size, std::vector<uint8_t>* patched) {
    bool sawSps = false;
    h264::SpsInfo info;
    h264::SpsPatch result = h264::SpsPatch::Invalid;
    const int minLevel = options_.spsLevel31 ? 31 : 0;
    const bool changed = h264::patchAccessUnit(data, size, patched, &sawSps, &info, &result, minLevel);
    if (!sawSps) {
        return false;
    }

    std::string summary = "SPS ";
    summary += result == h264::SpsPatch::Invalid ? "unreadable" : h264::describeSps(info);
    summary += " | ";
    summary += options_.spsLowLatency ? h264::describePatch(result, minLevel) : "patch off";
    if (summary != streamSummary_) {
        streamSummary_ = summary;
        if (Log::isInfo()) Log_i("%s", summary.c_str());
        VideoStats::instance().setStreamSummary(summary);
    }
    return options_.spsLowLatency && changed;
}
