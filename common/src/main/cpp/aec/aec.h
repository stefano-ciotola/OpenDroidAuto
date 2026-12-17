/*
 * JazzPlay's echo canceller for calls: the far end's voice, which JazzPlay
 * itself plays through the car's speakers, is taken out of what the car's
 * microphone hears before it goes back to the phone.
 *
 * The Honda's own echo canceller (an AK7736 DSP) only works for its Bluetooth
 * calls, where Android is not in the audio path; Android's is not bound to
 * any source on this head unit. JazzPlay has both signals, so it does it here:
 *
 *   1. the delay between "written to the AudioTrack" and "its echo read from
 *      the microphone" (a few hundred ms of buffers, and it moves when the
 *      playback underruns) is found by correlating the two signals, and
 *      checked twice a second from then on;
 *   2. speexdsp's adaptive filter (speexdsp/, BSD) takes the echo out;
 *   3. its post-filter takes most of what is left, and a little of the noise.
 *
 * Plain C, no Android in it: the same file runs in the tests on a PC
 * (tools/native/aec_test.sh, tools/aec/honda_sim.py). Not thread safe: one
 * thread per canceller.
 */
#ifndef JAZZPLAY_AEC_H
#define JAZZPLAY_AEC_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define JAZZ_AEC_RATE 16000
/* Samples are taken in multiples of this: 10 ms. */
#define JAZZ_AEC_FRAME 160

typedef struct JazzAec JazzAec;

typedef struct {
    int delay_ms;     /* the delay in use, from the reference handed over to its echo; -1 before any estimate */
    int locked;       /* 1 while the echo is found at that delay */
    int relocks;      /* times the delay was found anew (the playback moved) */
    int at_edge;      /* 1 if the match sits at the shortest or longest delay searched */
    int erle_db;      /* echo the filter took out while the far end talked, best of the last seconds; 0 if none */
    int score_pct;    /* how well the two signals match at that delay, 0-100 */
    int far_active;   /* 1 while something is being played */
} JazzAecStats;

/* noise_suppress_db: how far the steady noise may be pushed down (0 to 30). */
JazzAec* jazz_aec_create(int noise_suppress_db);
void jazz_aec_destroy(JazzAec* aec);

/* A delay to start from (the one the last session ended with), ms; <0 for none. */
void jazz_aec_set_delay_hint(JazzAec* aec, int delay_ms);

/*
 * mic: n samples from the microphone; ref: the n samples JazzPlay played at
 * the same place of the timeline (zeros where nothing played); out: the
 * microphone without the echo. n must be a multiple of JAZZ_AEC_FRAME, or the
 * microphone is copied through unchanged. mic and out may be the same buffer.
 * The output is one frame (10 ms) late: the post-filter works on overlapping
 * windows.
 */
void jazz_aec_process(JazzAec* aec, const int16_t* mic, const int16_t* ref, int16_t* out, int n);

void jazz_aec_get_stats(const JazzAec* aec, JazzAecStats* stats);

#ifdef __cplusplus
}
#endif

#endif
