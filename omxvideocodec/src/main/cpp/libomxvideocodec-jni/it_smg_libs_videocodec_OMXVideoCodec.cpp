#include "it_smg_libs_videocodec_OMXVideoCodec.h"
#include "VideoStats.h"
#include "StreamRecorder.h"
#include <Log.h>

jfieldID JOMXVideoCodec::handleId = nullptr;

JOMXVideoCodec::JOMXVideoCodec(JNIEnv *env, jobject jvideocodec) :
        JNIBase(env, jvideocodec, "JOMXVideoCodec"), omxVideoCodec_(new OMXVideoCodec()){

    initJavaMethods();
}

void JOMXVideoCodec::initJavaMethods() {
}

JOMXVideoCodec::Pointer JOMXVideoCodec::getJOMXVideoCodec(JNIEnv *env, jobject jvideocodec) {
    return (JOMXVideoCodec::Pointer)env->GetLongField(jvideocodec, JOMXVideoCodec::handleId);
}

void JOMXVideoCodec::setNativeWindow(ANativeWindow* nativeWindow, int width, int height){
    omxVideoCodec_->setNativeWindow(nativeWindow, width, height);
}

status_t JOMXVideoCodec::init(int fps, int options){
    return omxVideoCodec_->init(fps, DecoderOptions::fromBits(options));
}

void JOMXVideoCodec::shutdown(){
    omxVideoCodec_->shutdown();
    if (Log::isVerbose()) Log_v("shutdown complete");
}

void JOMXVideoCodec::queueBuffer(common::DataConstBuffer &b, int64_t timestamp) {
    omxVideoCodec_->queueBuffer(b, timestamp);
}

void JOMXVideoCodec::setSps(common::DataConstBuffer &b){
    omxVideoCodec_->setSps(b);
}

JOMXVideoCodec::~JOMXVideoCodec() {
    if (Log::isVerbose()) Log_v("delete omxVideoCodec_");
    delete omxVideoCodec_;
}

////////////////////////////////////////////////////////////////////////////////////////////////////

extern "C"
JNIEXPORT void JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeInit(JNIEnv *env, jclass clazz) {
    jclass _class = env->FindClass("it/smg/libs/omxvideocodec/OMXVideoCodec");
    JOMXVideoCodec::handleId = env->GetFieldID(_class, "handle_", "J");

    env->DeleteLocalRef(_class);
    _class = nullptr;
}

extern "C"
JNIEXPORT jlong JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeSetup(JNIEnv* env, jobject thiz) {
    auto jOMXVideoCodec = new JOMXVideoCodec(env, thiz);
    return (jlong)((size_t)jOMXVideoCodec);
}

extern "C"
JNIEXPORT void JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeSurfaceInit(JNIEnv *env, jobject thiz, jobject surface, jint width, jint height) {
    JOMXVideoCodec::Pointer jOMXVideoCodec = JOMXVideoCodec::getJOMXVideoCodec(env, thiz);

    ANativeWindow* nativeWindow = ANativeWindow_fromSurface(env, surface);
    jOMXVideoCodec->setNativeWindow(nativeWindow, width, height);
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeDecoderInit(JNIEnv *env, jobject thiz, jint fps, jint options) {
    JOMXVideoCodec::Pointer jOMXVideoCodec = JOMXVideoCodec::getJOMXVideoCodec(env, thiz);
    status_t ret = jOMXVideoCodec->init(fps, options);

    return ret == 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT void JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeBenchReset(JNIEnv *env, jclass clazz) {
    VideoStats::instance().benchReset();
}

extern "C"
JNIEXPORT jstring JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeBenchResult(JNIEnv *env, jclass clazz) {
    return env->NewStringUTF(VideoStats::instance().benchResult().c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeSetRecordDirectory(JNIEnv *env, jclass clazz, jstring directory) {
    std::string path;
    if (directory != nullptr) {
        const char* chars = env->GetStringUTFChars(directory, nullptr);
        if (chars != nullptr) {
            path = chars;
            env->ReleaseStringUTFChars(directory, chars);
        }
    }
    StreamRecorder::instance().setDirectory(path);
}

extern "C"
JNIEXPORT jstring JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeStatsReport(JNIEnv *env, jclass clazz) {
    // The report is plain ASCII, as NewStringUTF requires.
    const std::string report = VideoStats::instance().lastReport();
    if (report.empty()) {
        return nullptr;
    }
    return env->NewStringUTF(report.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeDelete(JNIEnv *env, jobject thiz) {
    JOMXVideoCodec::Pointer jOMXVideoCodec = JOMXVideoCodec::getJOMXVideoCodec(env, thiz);
    jOMXVideoCodec->shutdown();
    delete jOMXVideoCodec;
    if (Log::isVerbose()) Log_v("deleted");
}


extern "C"
JNIEXPORT void JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeConsume(JNIEnv *env, jobject thiz, jobject buf, jint len, jlong t) {
    JOMXVideoCodec::Pointer jOMXVideoCodec = JOMXVideoCodec::getJOMXVideoCodec(env, thiz);

    auto *bufferData = (jbyte *) env->GetDirectBufferAddress(buf);
    common::DataConstBuffer buffer(bufferData, len);
    auto timestamp = static_cast<int64_t>(t);

    jOMXVideoCodec->queueBuffer(buffer, timestamp);
}

extern "C"
JNIEXPORT void JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeSetSps(JNIEnv *env, jobject thiz, jobject buf, jint len) {
    JOMXVideoCodec::Pointer jOMXVideoCodec = JOMXVideoCodec::getJOMXVideoCodec(env, thiz);

    auto *bufferData = (jbyte *) env->GetDirectBufferAddress(buf);
    common::DataConstBuffer buffer(bufferData, len);

    jOMXVideoCodec->setSps(buffer);
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeTakeSoftwareOverload(JNIEnv *env, jclass clazz) {
    return OMXVideoCodec::takeSoftwareOverload() ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_it_smg_libs_omxvideocodec_OMXVideoCodec_nativeSoftwareOverloadReason(JNIEnv *env, jclass clazz) {
    // Plain ASCII ("queue min 14, flushes 1"), as NewStringUTF requires.
    const std::string reason = OMXVideoCodec::softwareOverloadReason();
    if (reason.empty()) {
        return nullptr;
    }
    return env->NewStringUTF(reason.c_str());
}
