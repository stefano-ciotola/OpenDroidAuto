#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

class ISVCDecoder;

// H.264 decoding in software with OpenH264 (openh264/, BSD), instead of the
// Nvidia decoder through OMXCodec (DecoderOptions::software).
//
// hu15 (github.com/omgmog/hu15) decodes this way on the same Tegra 3 head
// units: 29.4 fps over 21 minutes, 17.9 ms per frame, with a phone's
// Constrained Baseline stream. Every frame comes out of the call that
// decoded it (DecodeFrameNoDelay): no frame waits in the decoder for the
// next one, which is what keeps the Nvidia decoder's frames on hold.
// Outside Baseline (the box sends High) that needs the ODA patch in
// openh264/codec/decoder/plus/src/welsDecoderExt.cpp, ReorderPicturesInDisplay:
// unpatched, OpenH264 holds each picture until the next one in case it must
// be reordered, and ignores max_num_reorder_frames = 0 in the VUI. Do not use
// FlushFrame() for it: in single-thread mode it never gives the picture back
// to the pool (m_pPicBuff is null), and decoding fails after a few frames.
class SoftwareVideoDecoder {
public:
    struct Frame {
        const uint8_t* planes[3] = {nullptr, nullptr, nullptr};
        int strideY = 0;
        int strideC = 0;
        int width = 0;
        int height = 0;
    };

    SoftwareVideoDecoder() = default;
    ~SoftwareVideoDecoder();

    SoftwareVideoDecoder(const SoftwareVideoDecoder&) = delete;
    SoftwareVideoDecoder& operator=(const SoftwareVideoDecoder&) = delete;

    bool init(std::string* error);

    // One access unit or parameter sets, Annex B. True when a picture came
    // out; its planes stay valid until the next call.
    bool decode(const uint8_t* data, std::size_t size, Frame* frame);

    void release();

    // "OpenH264 2.4.1"
    std::string version() const;
    // Calls that reported a bitstream error (the decoder conceals them).
    uint64_t errors() const { return errors_; }

private:
    ISVCDecoder* decoder_ = nullptr;
    uint64_t errors_ = 0;
};
