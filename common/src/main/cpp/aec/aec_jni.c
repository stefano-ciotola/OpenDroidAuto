/* it.smg.libs.common.SpeexEcho: the echo canceller (aec.h) for the app. */
#include <jni.h>
#include <stdint.h>

#include "aec.h"

#define NATIVE(name) Java_it_smg_libs_common_SpeexEcho_##name

/* What nativeStats fills, in this order (SpeexEcho.STAT_*). */
#define STATS 7

static JazzAec* from_handle(jlong handle) {
    return (JazzAec*) (intptr_t) handle;
}

JNIEXPORT jlong JNICALL NATIVE(nativeCreate)(JNIEnv* env, jclass clazz, jint noise_suppress_db) {
    (void) env;
    (void) clazz;
    return (jlong) (intptr_t) jazz_aec_create((int) noise_suppress_db);
}

JNIEXPORT void JNICALL NATIVE(nativeDestroy)(JNIEnv* env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    jazz_aec_destroy(from_handle(handle));
}

JNIEXPORT void JNICALL NATIVE(nativeHint)(JNIEnv* env, jclass clazz, jlong handle, jint delay_ms) {
    (void) env;
    (void) clazz;
    jazz_aec_set_delay_hint(from_handle(handle), (int) delay_ms);
}

/*
 * mic: samples * 2 bytes of 16-bit PCM in the machine's byte order, changed
 * in place; ref: as many samples. Returns the samples done, or a negative
 * number with the microphone untouched.
 */
JNIEXPORT jint JNICALL NATIVE(nativeProcess)(JNIEnv* env, jclass clazz, jlong handle,
                                              jbyteArray mic, jshortArray ref, jint samples) {
    JazzAec* aec = from_handle(handle);
    jbyte* mic_data;
    jshort* ref_data;
    (void) clazz;
    if (aec == NULL || mic == NULL || ref == NULL || samples <= 0 || samples % JAZZ_AEC_FRAME != 0) {
        return -1;
    }
    if ((*env)->GetArrayLength(env, mic) < samples * 2 || (*env)->GetArrayLength(env, ref) < samples) {
        return -2;
    }
    mic_data = (jbyte*) (*env)->GetPrimitiveArrayCritical(env, mic, NULL);
    if (mic_data == NULL) {
        return -3;
    }
    ref_data = (jshort*) (*env)->GetPrimitiveArrayCritical(env, ref, NULL);
    if (ref_data == NULL) {
        (*env)->ReleasePrimitiveArrayCritical(env, mic, mic_data, JNI_ABORT);
        return -3;
    }
    jazz_aec_process(aec, (const int16_t*) mic_data, (const int16_t*) ref_data, (int16_t*) mic_data, (int) samples);
    (*env)->ReleasePrimitiveArrayCritical(env, ref, ref_data, JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, mic, mic_data, 0);
    return samples;
}

JNIEXPORT void JNICALL NATIVE(nativeStats)(JNIEnv* env, jclass clazz, jlong handle, jintArray out) {
    JazzAecStats stats;
    jint values[STATS];
    jsize length;
    (void) clazz;
    if (out == NULL) {
        return;
    }
    jazz_aec_get_stats(from_handle(handle), &stats);
    values[0] = stats.delay_ms;
    values[1] = stats.locked;
    values[2] = stats.relocks;
    values[3] = stats.at_edge;
    values[4] = stats.erle_db;
    values[5] = stats.score_pct;
    values[6] = stats.far_active;
    length = (*env)->GetArrayLength(env, out);
    (*env)->SetIntArrayRegion(env, out, 0, length < STATS ? length : STATS, values);
}
