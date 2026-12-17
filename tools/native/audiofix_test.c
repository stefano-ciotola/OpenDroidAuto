/*
 * Host test of common/src/main/cpp/audiofix/audiofix_jni.c: the walk back
 * over the sound server's handles, against a stand-in for libmedia.so that
 * records what it is asked (built by audiofix_test.sh from this same file
 * with -DFAKE_MEDIA).
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef FAKE_MEDIA

/* The stand-in library: same mangled names as the Honda's libmedia.so. */
#define MAX_CALLS 30000
static int calls_[MAX_CALLS];
static int count_;
static int next_id_ = 800;

void _ZN7android11AudioSystem12releaseInputEi(int handle) {
    if (count_ < MAX_CALLS) {
        calls_[count_] = handle;
    }
    count_++;
}

int _ZN7android11AudioSystem17newAudioSessionIdEv(void) {
    return next_id_++;
}

void fake_media_set_next_id(int id) {
    next_id_ = id;
    count_ = 0;
}

int fake_media_count(void) {
    return count_;
}

int fake_media_call(int index) {
    return calls_[index];
}

#else

#include <jni.h>

jint JNICALL Java_it_smg_libs_common_AudioServerRepair_nativeReleaseInputs(JNIEnv* env, jclass clazz, jint span);

void fake_media_set_next_id(int id);
int fake_media_count(void);
int fake_media_call(int index);

static int failures_;

static void check(int ok, const char* what) {
    if (!ok) {
        printf("FAILED: %s\n", what);
        failures_++;
    }
}

static int release(int span) {
    return Java_it_smg_libs_common_AudioServerRepair_nativeReleaseInputs(NULL, NULL, span);
}

int main(void) {
    int i;
    int result;

    /* The usual case: 64 handles back from a fresh id, newest first, the id itself left alone. */
    fake_media_set_next_id(800);
    result = release(64);
    check(result == 800, "returns the fresh id");
    check(fake_media_count() == 64, "64 requests");
    check(fake_media_call(0) == 799, "starts just under the fresh id");
    check(fake_media_call(63) == 736, "ends 64 under it");
    for (i = 1; i < 64; i++) {
        check(fake_media_call(i) == fake_media_call(i - 1) - 1, "one by one, going back");
    }

    /* Fewer handles than asked: stops at 1, never zero or below. */
    fake_media_set_next_id(10);
    result = release(4096);
    check(result == 10, "returns the fresh id when the counter is young");
    check(fake_media_count() == 9, "only the handles that exist");
    check(fake_media_call(8) == 1, "down to 1");

    /* A nonsense span does nothing at all. */
    fake_media_set_next_id(500);
    check(release(0) < 0, "span 0 refused");
    check(release(-5) < 0, "negative span refused");
    check(fake_media_count() == 0, "nothing asked for a refused span");

    /* A huge span is cut to the limit. */
    fake_media_set_next_id(1000000);
    result = release(2000000000);
    check(result == 1000000, "returns the fresh id for a huge span");
    check(fake_media_count() == 20000, "never more than 20000 requests");

    /* A counter that gives nothing usable. */
    fake_media_set_next_id(1);
    check(release(64) < 0, "no handles below id 1");
    check(fake_media_count() == 0, "nothing asked without an id");
    fake_media_set_next_id(-7);
    check(release(64) < 0, "a negative id is refused");

    if (failures_ == 0) {
        printf("audiofix: all checks passed\n");
    }
    return failures_ == 0 ? 0 : 1;
}

#endif
