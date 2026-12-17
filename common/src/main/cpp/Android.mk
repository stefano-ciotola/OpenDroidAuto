LOCAL_PATH:= $(call my-dir)

include $(CLEAR_VARS)

EXT_LIB := $(LOCAL_PATH)/../../../../ext-libs
ANDROID_LIB := $(EXT_LIB)/$(TARGET_ARCH_ABI)/system/hrv

LOCAL_MODULE    := common

LOCAL_SRC_FILES := Log.cpp \
                   JNIBase.cpp \
                   Data.cpp \
                   Backtrace.cpp

LOCAL_C_INCLUDES := $(LOCAL_PATH)/include \
                    $(EXT_LIB)/include/base \
                    $(EXT_LIB)/include/system/core

LOCAL_LDFLAGS       += -rdynamic

LOCAL_LDLIBS := -lz -llog -landroid
LOCAL_LDLIBS += -l$(ANDROID_LIB)/libandroid_runtime.so -l$(ANDROID_LIB)/libcutils.so

LOCAL_EXPORT_C_INCLUDES := $(LOCAL_PATH)/include

LOCAL_CFLAGS := -funwind-tables -Wl,--no-merge-exidx-entries -fno-omit-frame-pointer
LOCAL_ARM_NEON := true

include $(BUILD_SHARED_LIBRARY)

# The echo canceller for calls (aec/aec.h), a library of its own: it is loaded
# only when the option is on (it.smg.libs.common.SpeexEcho), and if it ever
# failed to load, common - which the whole app needs - would not be touched.
# Plain C, no STL. ARM code at -O2: it is all arithmetic in loops.
include $(CLEAR_VARS)

LOCAL_MODULE    := jazzaec

LOCAL_SRC_FILES := aec/aec.c \
                   aec/aec_jni.c \
                   aec/speexdsp/mdf.c \
                   aec/speexdsp/preprocess.c \
                   aec/speexdsp/fftwrap.c \
                   aec/speexdsp/smallft.c \
                   aec/speexdsp/filterbank.c

LOCAL_C_INCLUDES := $(LOCAL_PATH)/aec \
                    $(LOCAL_PATH)/aec/speexdsp

LOCAL_CFLAGS := -DHAVE_CONFIG_H -O2 -fvisibility=hidden
LOCAL_ARM_MODE := arm
LOCAL_ARM_NEON := true

LOCAL_LDLIBS := -lm

include $(BUILD_SHARED_LIBRARY)

# AudioServerRepair (audiofix/audiofix_jni.c): frees a recording stuck in the
# Honda's sound server. A library of its own for the same reason as jazzaec:
# loaded only when a microphone opening is refused or hangs, and if it could
# not load, nothing else would be touched. Plain C.
include $(CLEAR_VARS)

LOCAL_MODULE    := jazzaudiofix

LOCAL_SRC_FILES := audiofix/audiofix_jni.c

LOCAL_CFLAGS := -Os -fvisibility=hidden

LOCAL_LDLIBS := -ldl

include $(BUILD_SHARED_LIBRARY)
