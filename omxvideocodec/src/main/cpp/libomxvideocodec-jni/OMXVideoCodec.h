#pragma once

#include <sys/types.h>
#include "DecoderOptions.h"
#include "H264SliceInfo.h"
#include "OMXSource.h"
#include "OMXDecoder.h"
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <string>
#include <thread>
#include <vector>
#include <android/looper.h>

struct ScreenSize {
    int height = 0;
    int width = 0;
};

class OMXVideoCodec {
public:
    // Set when the software decoder could not keep up (SoftwareLoadMonitor):
    // the app then restarts the video with the Nvidia decoder, if the
    // projection was in front all along. Read and clear.
    static bool takeSoftwareOverload() { return sSoftwareOverload_.exchange(false); }
    // What the monitor saw for the last overload ("queue min 14, flushes 1").
    static std::string softwareOverloadReason();
private:
    static void setSoftwareOverloadReason(const std::string& reason);
    static std::atomic<bool> sSoftwareOverload_;
public:
    typedef OMXVideoCodec* Pointer;

    OMXVideoCodec();

    status_t init(int fps, const DecoderOptions& options);
    void shutdown();
    void setNativeWindow(ANativeWindow* nativeWindow, int width, int height);

    OMXSource::Pointer source();
    OMXDecoder::Pointer decoder();
    void queueBuffer(common::DataConstBuffer& b, int64_t timestamp);

    void setSps(common::DataConstBuffer &b);

    ~OMXVideoCodec();
private:
    void init_omxDecoderThread();
    // DecoderOptions::software: OpenH264 and OpenGL ES 2 on this thread.
    void runSoftwareDecoder();
    // The options every decoder shares, for the summary line.
    std::string commonSummary() const;
    void signalInitialized(status_t status);
    // Applies the low-latency SPS rewrite when it is enabled and reports the
    // stream parameters; true when patched holds the buffer to decode.
    bool rewriteSps(const uint8_t* data, std::size_t size, std::vector<uint8_t>* patched);

    OMXSource::Pointer omxSource_;
    // OMXSource is reference counted: OMXCodec, and with early release the
    // decoder's observer, hold it too. This keeps it alive as long as the
    // codec, whatever they do.
    sp<OMXSource> sourceRef_;
    OMXDecoder::Pointer omxDecoder_;

    std::thread omxDecoderThread_;
    std::mutex codecMutex_;
    std::condition_variable omxDecoderCond_;

//    bool omxDecoderThreadRunning_;
    bool decoderThreadInitialized_;
    bool decoderThreadQuitFlag_;
    sp<ANativeWindow> nativeWindow_;
    ScreenSize screenSize_;
    int fps_;
    DecoderOptions options_;
    bool statsStarted_;
    std::string streamSummary_;
    // QP of each picture's first slice, for the overlay (only while it is on).
    h264::SliceQpReader qpReader_;
    // Set by the decoder thread before it signals that it is initialized.
    status_t initStatus_;
};
