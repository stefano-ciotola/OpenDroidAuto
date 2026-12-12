# OpenH264 2.4.1 decoder (github.com/cisco/openh264, tag v2.4.1, BSD 2-clause:
# see LICENSE), for the software video decoder (SoftwareVideoDecoder.h).
# Only the decoder and the common code it needs; flags as OpenH264's own
# Android build for armeabi-v7a (build/platform-android-r18b.mk, build/arch.mk).
#
# Local change (keep it when updating OpenH264): in
# codec/decoder/plus/src/welsDecoderExt.cpp, ReorderPicturesInDisplay, until
# the first B slice each picture goes out at once, as in Baseline, instead of
# waiting for the next one (look for "ODA patch"). Member m_bOdaSawBSlice in
# codec/decoder/plus/inc/welsDecoderExt.h.

LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)

LOCAL_MODULE := openh264dec
LOCAL_ARM_MODE := arm
LOCAL_ARM_NEON := true

LOCAL_C_INCLUDES := $(LOCAL_PATH)/codec/api/wels \
                    $(LOCAL_PATH)/codec/common/inc \
                    $(LOCAL_PATH)/codec/common/arm \
                    $(LOCAL_PATH)/codec/decoder/core/inc \
                    $(LOCAL_PATH)/codec/decoder/plus/inc

LOCAL_EXPORT_C_INCLUDES := $(LOCAL_PATH)/codec/api/wels

LOCAL_CFLAGS := -DANDROID_NDK -DHAVE_NEON -DGENERATED_VERSION_HEADER -O3 -fpic -w
LOCAL_CPPFLAGS := -fno-rtti -fno-exceptions

LOCAL_SRC_FILES := \
    codec/common/src/WelsTaskThread.cpp \
    codec/common/src/WelsThread.cpp \
    codec/common/src/WelsThreadLib.cpp \
    codec/common/src/WelsThreadPool.cpp \
    codec/common/src/common_tables.cpp \
    codec/common/src/copy_mb.cpp \
    codec/common/src/cpu.cpp \
    codec/common/src/crt_util_safe_x.cpp \
    codec/common/src/deblocking_common.cpp \
    codec/common/src/expand_pic.cpp \
    codec/common/src/intra_pred_common.cpp \
    codec/common/src/mc.cpp \
    codec/common/src/memory_align.cpp \
    codec/common/src/sad_common.cpp \
    codec/common/src/utils.cpp \
    codec/common/src/welsCodecTrace.cpp \
    codec/decoder/core/src/au_parser.cpp \
    codec/decoder/core/src/bit_stream.cpp \
    codec/decoder/core/src/cabac_decoder.cpp \
    codec/decoder/core/src/deblocking.cpp \
    codec/decoder/core/src/decode_mb_aux.cpp \
    codec/decoder/core/src/decode_slice.cpp \
    codec/decoder/core/src/decoder.cpp \
    codec/decoder/core/src/decoder_core.cpp \
    codec/decoder/core/src/decoder_data_tables.cpp \
    codec/decoder/core/src/error_concealment.cpp \
    codec/decoder/core/src/fmo.cpp \
    codec/decoder/core/src/get_intra_predictor.cpp \
    codec/decoder/core/src/manage_dec_ref.cpp \
    codec/decoder/core/src/memmgr_nal_unit.cpp \
    codec/decoder/core/src/mv_pred.cpp \
    codec/decoder/core/src/parse_mb_syn_cabac.cpp \
    codec/decoder/core/src/parse_mb_syn_cavlc.cpp \
    codec/decoder/core/src/pic_queue.cpp \
    codec/decoder/core/src/rec_mb.cpp \
    codec/decoder/core/src/wels_decoder_thread.cpp \
    codec/decoder/plus/src/welsDecoderExt.cpp \
    codec/common/arm/copy_mb_neon.S \
    codec/common/arm/deblocking_neon.S \
    codec/common/arm/expand_picture_neon.S \
    codec/common/arm/intra_pred_common_neon.S \
    codec/common/arm/mc_neon.S \
    codec/decoder/core/arm/block_add_neon.S \
    codec/decoder/core/arm/intra_pred_neon.S

LOCAL_STATIC_LIBRARIES := cpufeatures

include $(BUILD_STATIC_LIBRARY)

$(call import-module,android/cpufeatures)
