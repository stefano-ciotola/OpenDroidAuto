#include "SoftwareVideoDecoder.h"
#include <Log.h>
#include <codec_api.h>
#include <codec_ver.h>
#include <cstring>

namespace {

void traceCallback(void* /*context*/, int level, const char* message) {
    if (message == nullptr) {
        return;
    }
    if (level <= WELS_LOG_ERROR) {
        Log_e("openh264: %s", message);
    } else if (Log::isInfo()) {
        Log_i("openh264: %s", message);
    }
}

} // namespace

SoftwareVideoDecoder::~SoftwareVideoDecoder() {
    release();
}

bool SoftwareVideoDecoder::init(std::string* error) {
    if (WelsCreateDecoder(&decoder_) != 0 || decoder_ == nullptr) {
        *error = "WelsCreateDecoder";
        decoder_ = nullptr;
        return false;
    }

    int traceLevel = WELS_LOG_WARNING;
    decoder_->SetOption(DECODER_OPTION_TRACE_LEVEL, &traceLevel);
    WelsTraceCallback callback = &traceCallback;
    decoder_->SetOption(DECODER_OPTION_TRACE_CALLBACK, reinterpret_cast<void*>(&callback));

    SDecodingParam param;
    memset(&param, 0, sizeof(param));
    param.uiTargetDqLayer = 0xff;
    // A damaged slice is patched from the previous picture instead of
    // freezing the image until the next keyframe.
    param.eEcActiveIdc = ERROR_CON_SLICE_MV_COPY_CROSS_IDR_FREEZE_RES_CHANGE;
    param.sVideoProperty.eVideoBsType = VIDEO_BITSTREAM_AVC;
    const long ret = decoder_->Initialize(&param);
    if (ret != 0) {
        *error = "Initialize " + std::to_string(ret);
        WelsDestroyDecoder(decoder_);
        decoder_ = nullptr;
        return false;
    }
    if (Log::isInfo()) Log_i("software video: %s ready", version().c_str());
    return true;
}

bool SoftwareVideoDecoder::decode(const uint8_t* data, std::size_t size, Frame* frame) {
    if (decoder_ == nullptr || data == nullptr || size == 0) {
        return false;
    }
    unsigned char* planes[3] = {nullptr, nullptr, nullptr};
    SBufferInfo info;
    memset(&info, 0, sizeof(info));
    const DECODING_STATE state = decoder_->DecodeFrameNoDelay(data, static_cast<int>(size), planes, &info);
    if (state != dsErrorFree) {
        ++errors_;
        if (Log::isDebug()) Log_d("software video: decode state 0x%x", static_cast<unsigned>(state));
    }
    if (info.iBufferStatus != 1 || planes[0] == nullptr || planes[1] == nullptr || planes[2] == nullptr) {
        return false;
    }
    frame->planes[0] = planes[0];
    frame->planes[1] = planes[1];
    frame->planes[2] = planes[2];
    frame->width = info.UsrData.sSystemBuffer.iWidth;
    frame->height = info.UsrData.sSystemBuffer.iHeight;
    frame->strideY = info.UsrData.sSystemBuffer.iStride[0];
    frame->strideC = info.UsrData.sSystemBuffer.iStride[1];
    return frame->width > 0 && frame->height > 0;
}

void SoftwareVideoDecoder::release() {
    if (decoder_ != nullptr) {
        decoder_->Uninitialize();
        WelsDestroyDecoder(decoder_);
        decoder_ = nullptr;
    }
}

std::string SoftwareVideoDecoder::version() const {
    // WelsGetCodecVersion() lives in the encoder, which is not built.
    return "OpenH264 " + std::to_string(OPENH264_MAJOR) + "." + std::to_string(OPENH264_MINOR) + "."
           + std::to_string(OPENH264_REVISION);
}
