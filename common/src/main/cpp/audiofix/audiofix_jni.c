/*
 * Frees a recording that is stuck inside the Honda's sound server.
 *
 * Android 4.0's AudioFlinger starts a recording by waiting, with no time
 * limit, for the first read of the microphone to bring something
 * (RecordThread::start, mStartStopCond). This head unit's audio driver answers
 * "nothing read" instead of an error when the capture stumbles (an overrun it
 * recovered from, a short read): the wait goes on, each empty read uses up a
 * piece of the application's buffer all the same, and once that is full the
 * server stops reading. The start then never returns, the application cannot
 * stop or release its AudioRecord (they wait on the lock the start holds), and
 * even after the application dies the server keeps the input "active": every
 * later opening of the microphone is refused ("other input already started")
 * until the head unit restarts. Seen in the car on 17 December 2026.
 *
 * The way out is the one the server itself would take if the recorder were
 * released: AudioSystem::releaseInput(handle) closes the input, its thread
 * ends and the stuck start returns. (It returns "started": the same function
 * answers with the wrong variable when a start fails. Whoever was waiting
 * must not believe it: the recorder is dead. MicOpener closes it and opens
 * another.) The handle of an input that
 * another process left behind is not known here, but handles come from the
 * same counter as audio session ids (AudioFlinger::nextUniqueId), so this
 * walks back from a fresh id. Asking to release a number that is not an input
 * does nothing (the policy manager logs a warning and returns); outputs and
 * sessions are never touched.
 *
 * The two functions are C++ statics of libmedia.so, looked up by their mangled
 * names: if this system does not have them, nothing is done.
 */
#include <jni.h>
#include <dlfcn.h>
#include <stddef.h>

typedef void (*release_input_fn)(int);
typedef int (*new_session_id_fn)(void);

enum {
    AUDIOFIX_BAD_SPAN = -1,
    AUDIOFIX_NO_LIBRARY = -2,
    AUDIOFIX_NO_SYMBOLS = -3,
    AUDIOFIX_NO_ID = -4,
    /* Never more than this in one call, whatever is asked. */
    AUDIOFIX_MAX_SPAN = 20000
};

/*
 * Asks the sound server to release every input whose handle is one of the
 * `span` numbers below a fresh audio id. Returns that id (positive), or one of
 * the negative values above.
 */
JNIEXPORT jint JNICALL
Java_it_smg_libs_common_AudioServerRepair_nativeReleaseInputs(JNIEnv* env, jclass clazz, jint span)
{
    void* media;
    release_input_fn release_input;
    new_session_id_fn new_session_id;
    int top;
    int from;
    int handle;

    (void) env;
    (void) clazz;

    if (span <= 0) {
        return AUDIOFIX_BAD_SPAN;
    }
    if (span > AUDIOFIX_MAX_SPAN) {
        span = AUDIOFIX_MAX_SPAN;
    }
    /* Already loaded in every application process; this only finds it. */
    media = dlopen("libmedia.so", RTLD_NOW);
    if (media == NULL) {
        return AUDIOFIX_NO_LIBRARY;
    }
    release_input = (release_input_fn) dlsym(media, "_ZN7android11AudioSystem12releaseInputEi");
    new_session_id = (new_session_id_fn) dlsym(media, "_ZN7android11AudioSystem17newAudioSessionIdEv");
    if (release_input == NULL || new_session_id == NULL) {
        return AUDIOFIX_NO_SYMBOLS;
    }
    top = new_session_id();
    if (top <= 1) {
        return AUDIOFIX_NO_ID;
    }
    from = top - span;
    if (from < 1) {
        from = 1;
    }
    for (handle = top - 1; handle >= from; --handle) {
        release_input(handle);
    }
    return top;
}
