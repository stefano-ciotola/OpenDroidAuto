/* See aec.h. */
#include "aec.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>
#ifdef JAZZ_AEC_TRACE
#include <stdio.h>
#endif

#include "speexdsp/speex/speex_echo.h"
#include "speexdsp/speex/speex_preprocess.h"

#define FRAME JAZZ_AEC_FRAME
/* The adaptive filter's length, 100 ms: the guard the reference is early by
   and the cabin's response, short in a car. */
#define TAIL (FRAME * 10)
/* The reference goes to the filter this much before its echo: 6 ms. */
#define GUARD 96
/* Reference kept for the filter: the longest delay plus a frame, power of two. */
#define HIST 16384

/*
 * The delay is found by correlating the two waveforms, after a pre-emphasis
 * (less weight to the low road noise) and a decimation by 4: at 4 kHz, where
 * most of a voice is, in steps of 0.25 ms.
 */
#define DEC 4
#define DRATE (JAZZ_AEC_RATE / DEC)
#define MAX_LAG (DRATE * 9 / 10)          /* delays up to 900 ms */
#define WIN (DRATE * 4 / 10)              /* over 0.4 s of microphone */
#define DRING 8192                        /* >= WIN + MAX_LAG, power of two */
/* A whole search is spread over 25 frames (0.25 s), a slice in each. */
#define SCAN_PER_FRAME 150
/* While locked, a look 8 ms either side of the delay in use, twice a second. */
#define VERIFY_HALF 32
#define VERIFY_EVERY (DRATE / 2)
/* Searches start this far apart while not locked: more than the window, so
   two in a row look at different signal. */
#define SEARCH_EVERY (DRATE / 2)
/* A delay counts when two searches find it, this close (10 ms: the strongest
   arrival of the echo is now the direct sound, now a reflection) and within
   three seconds. Two voices that have nothing to do with each other can
   match by chance (measured: up to 0.47 on one search), but seldom twice at
   the same delay. */
#define CONFIRM_STEPS 40
#define CANDIDATE_LIFE (DRATE * 3)
/* Normalised correlation: found, and still there. With no echo at all the
   best of a whole search is usually 0.05 to 0.08. */
#define LOCK_SCORE 0.14f
#define KEEP_SCORE 0.07f
/* A second peak as high, far from the first: a tone or a beat, not a delay. */
#define FAR_STEPS 60
#define FAR_RATIO 0.75f
/* The echo's first arrival may be a little before its strongest one. */
#define EARLY_STEPS 24
#define EARLY_RATIO 0.6f
/* A reference quieter than this (16-bit rms, after the pre-emphasis and the
   sum of 4) over the window has no echo worth matching. */
#define REF_FLOOR 30.0f
/* The statistics' echo taken out: averaged over about 0.3 s of frames, and
   the best value fades by 1 dB a second of far-end sound. */
#define ERLE_STEP 0.03f
#define ERLE_DECAY 0.01f
/* Checks without the echo before the lock counts as lost. */
#define MISSES_TO_SEARCH 3
/* A search that lands this close (2 ms) to the delay in use found the same
   one; an echo arriving this much earlier, seen twice, moves it. A later
   peak is a reflection, or still inside the filter: nothing to do. */
#define SAME_STEPS 8
#define EARLIER_STEPS 8

enum { SEARCHING = 0, LOCKED = 1 };

struct JazzAec {
    SpeexEchoState* echo;
    SpeexPreprocessState* post;

    /* The reference as handed over, newest at hist_pos - 1. */
    int16_t hist[HIST];
    unsigned hist_pos;

    /* Both signals pre-emphasised and decimated, newest at dpos - 1. */
    float dmic[DRING];
    float dref[DRING];
    unsigned dpos;
    float pre_ref, pre_mic;
    float sum_ref, sum_mic;
    int sum_n;

    /* A search in progress: a snapshot, so the slices see the same signals. */
    int scanning;
    int scan_lag;
    float smic[WIN];
    float sref[WIN + MAX_LAG];
    float sref_energy[WIN + MAX_LAG + 1];
    float smic_energy;
    float scores[MAX_LAG + 1];
    /* The same for the check around the delay in use. */
    float vmic[WIN];
    float vref[WIN + 2 * VERIFY_HALF];
    float vmic_energy;

    int state;
    int delay;                            /* steps of DEC samples; -1 for none */
    int hinted;                           /* the delay is only last session's */
    int relocks, at_edge;
    float score;
    int misses, earlier_seen, earlier_to;
    int candidate;                        /* found once, to be found again; -1 none */
    unsigned candidate_at;                /* dpos when it was found */
    unsigned next_check;                  /* dpos of the next search or check */

    /* What the filter is fed with: delay in samples back in hist; -1 none. */
    int applied;

    /* Echo taken out by the filter (before the post-filter, which also takes
       noise out): microphone over filter output power where the far end is
       loud, over about 0.3 s, and the best of the last seconds (the driver
       talking over the echo only makes it look worse). */
    float erle_in, erle_out, erle_hold;
    int far_active;
};

static int clampi(int v, int lo, int hi) {
    return v < lo ? lo : v > hi ? hi : v;
}

static float absf(float v) {
    return v < 0.0f ? -v : v;
}

/* The sum of a[i] * b[i], as four sums side by side: no chain from one
   product to the next, and a shape the compiler can turn into NEON. */
static float dot(const float* a, const float* b, int n) {
    float s0 = 0.0f, s1 = 0.0f, s2 = 0.0f, s3 = 0.0f;
    int i;
    for (i = 0; i + 3 < n; i += 4) {
        s0 += a[i] * b[i];
        s1 += a[i + 1] * b[i + 1];
        s2 += a[i + 2] * b[i + 2];
        s3 += a[i + 3] * b[i + 3];
    }
    for (; i < n; i++) {
        s0 += a[i] * b[i];
    }
    return (s0 + s1) + (s2 + s3);
}

JazzAec* jazz_aec_create(int noise_suppress_db) {
    JazzAec* aec = (JazzAec*) calloc(1, sizeof(JazzAec));
    spx_int32_t value;
    if (!aec) {
        return NULL;
    }
    aec->echo = speex_echo_state_init(FRAME, TAIL);
    aec->post = speex_preprocess_state_init(FRAME, JAZZ_AEC_RATE);
    if (!aec->echo || !aec->post) {
        jazz_aec_destroy(aec);
        return NULL;
    }
    value = JAZZ_AEC_RATE;
    speex_echo_ctl(aec->echo, SPEEX_ECHO_SET_SAMPLING_RATE, &value);
    speex_preprocess_ctl(aec->post, SPEEX_PREPROCESS_SET_ECHO_STATE, aec->echo);
    /* The post-filter only acts with its noise suppression on. */
    value = 1;
    speex_preprocess_ctl(aec->post, SPEEX_PREPROCESS_SET_DENOISE, &value);
    value = -clampi(noise_suppress_db, 0, 30);
    speex_preprocess_ctl(aec->post, SPEEX_PREPROCESS_SET_NOISE_SUPPRESS, &value);
    /* Its gain control, voice detection and dereverberation stay off, as they
       are by default. */
    aec->delay = -1;
    aec->applied = -1;
    aec->candidate = -1;
    aec->state = SEARCHING;
    /* The first search as soon as the microphone's window is there: short
       delays show at once, longer ones as the reference's history grows. */
    aec->next_check = WIN;
    return aec;
}

void jazz_aec_destroy(JazzAec* aec) {
    if (!aec) {
        return;
    }
    if (aec->post) {
        speex_preprocess_state_destroy(aec->post);
    }
    if (aec->echo) {
        speex_echo_state_destroy(aec->echo);
    }
    free(aec);
}

void jazz_aec_set_delay_hint(JazzAec* aec, int delay_ms) {
    if (!aec || delay_ms < 0 || aec->delay >= 0) {
        return;
    }
    aec->delay = clampi(delay_ms * (DRATE / 1000), 0, MAX_LAG);
    aec->hinted = 1;
}

/* Feeds the filter from the delay in use; a new one makes its taps wrong. */
static void use_delay(JazzAec* aec) {
    const int applied = clampi(aec->delay * DEC - GUARD, 0, HIST - 2 * FRAME);
    if (applied != aec->applied) {
        if (aec->applied >= 0) {
            speex_echo_state_reset(aec->echo);
        }
        aec->applied = applied;
    }
}

/* The last WIN of the microphone and the reference before it, laid out in a
   row (vmic, vref) for verify(): no ring arithmetic in its loops. */
static void snapshot_for_verify(JazzAec* aec, int from_lag, int to_lag) {
    const unsigned mic_from = aec->dpos - WIN;
    const unsigned ref_from = mic_from - (unsigned) to_lag;
    const int ref_n = WIN + (to_lag - from_lag);
    int i;
    aec->vmic_energy = 0.0f;
    for (i = 0; i < WIN; i++) {
        aec->vmic[i] = aec->dmic[(mic_from + i) & (DRING - 1)];
        aec->vmic_energy += aec->vmic[i] * aec->vmic[i];
    }
    for (i = 0; i < ref_n; i++) {
        aec->vref[i] = aec->dref[(ref_from + i) & (DRING - 1)];
    }
}

/* Normalised correlation of that microphone window with the reference `back`
   steps before the latest one of the snapshot; 0 where nothing played. */
static float correlate_snapshot(const JazzAec* aec, int span, int back) {
    const float* ref = aec->vref + (span - back);
    const float er = dot(ref, ref, WIN);
    if (er < REF_FLOOR * REF_FLOOR * WIN || aec->vmic_energy <= 0.0f) {
        return 0.0f;
    }
    return dot(aec->vmic, ref, WIN) / (float) sqrt((double) aec->vmic_energy * er);
}

static void start_scan(JazzAec* aec) {
    const unsigned mic_from = aec->dpos - WIN;
    const unsigned ref_from = aec->dpos - WIN - MAX_LAG;
    float energy = 0.0f;
    int i;
    aec->smic_energy = 0.0f;
    for (i = 0; i < WIN; i++) {
        aec->smic[i] = aec->dmic[(mic_from + i) & (DRING - 1)];
        aec->smic_energy += aec->smic[i] * aec->smic[i];
    }
    aec->sref_energy[0] = 0.0f;
    for (i = 0; i < WIN + MAX_LAG; i++) {
        aec->sref[i] = aec->dref[(ref_from + i) & (DRING - 1)];
        energy += aec->sref[i] * aec->sref[i];
        aec->sref_energy[i + 1] = energy;
    }
    /* Nothing played in the whole stretch: nothing to look for. */
    if (energy < REF_FLOOR * REF_FLOOR * WIN || aec->smic_energy <= 0.0f) {
        return;
    }
    aec->scanning = 1;
    aec->scan_lag = 0;
}

/* The search is over: is there one clear delay? */
static void end_scan(JazzAec* aec) {
    int best = 0, i, first;
    float top, second = 0.0f;
    aec->scanning = 0;
    for (i = 1; i <= MAX_LAG; i++) {
        if (absf(aec->scores[i]) > absf(aec->scores[best])) {
            best = i;
        }
    }
    top = absf(aec->scores[best]);
    for (i = 0; i <= MAX_LAG; i++) {
        if ((i < best - FAR_STEPS || i > best + FAR_STEPS) && absf(aec->scores[i]) > second) {
            second = absf(aec->scores[i]);
        }
    }
#ifdef JAZZ_AEC_TRACE
    fprintf(stderr, "  scan at %.2f s: top %.3f at %d ms, far second %.3f, in use %d ms\n",
            aec->dpos / (float) DRATE, top, best * 1000 / DRATE, second,
            aec->delay >= 0 ? aec->delay * 1000 / DRATE : -1);
#endif
    if (aec->candidate >= 0 && aec->dpos - aec->candidate_at > CANDIDATE_LIFE) {
        aec->candidate = -1;
    }
    if (top < LOCK_SCORE || second > FAR_RATIO * top) {
        /* No clear delay in this stretch (silence, the driver talking over
           it, a tone): the one in use stays. */
        if (aec->state == LOCKED && aec->misses >= MISSES_TO_SEARCH) {
            aec->state = SEARCHING;
        }
        return;
    }
    first = best;
    for (i = best - 1; i >= 0 && i >= best - EARLY_STEPS; i--) {
        if (absf(aec->scores[i]) >= EARLY_RATIO * top) {
            first = i;
        }
    }
    if (aec->delay >= 0 && !aec->hinted && abs(first - aec->delay) <= SAME_STEPS) {
        /* The delay in use: the echo had only gone for a moment. */
        aec->candidate = -1;
        aec->score = top;
        aec->misses = 0;
        aec->earlier_seen = 0;
        aec->state = LOCKED;
        return;
    }
    if (aec->candidate < 0 || abs(first - aec->candidate) > CONFIRM_STEPS) {
        /* New: it has to show again before it is believed. */
        aec->candidate = first;
        aec->candidate_at = aec->dpos;
        return;
    }
    /* Found twice: the earlier of the two, so the filter has the whole echo. */
    if (aec->candidate < first) {
        first = aec->candidate;
    }
    aec->candidate = -1;
    aec->at_edge = best <= 2 || best >= MAX_LAG - 2;
    aec->score = top;
    aec->misses = 0;
    aec->earlier_seen = 0;
    if (aec->delay >= 0 && !aec->hinted) {
        aec->relocks++;
    }
    aec->delay = first;
    aec->hinted = 0;
    aec->state = LOCKED;
}

static void scan_slice(JazzAec* aec) {
    const int until = aec->scan_lag + SCAN_PER_FRAME;
    int lag;
    for (lag = aec->scan_lag; lag < until && lag <= MAX_LAG; lag++) {
        const float* ref = aec->sref + (MAX_LAG - lag);
        const float er = aec->sref_energy[MAX_LAG - lag + WIN] - aec->sref_energy[MAX_LAG - lag];
        if (er < REF_FLOOR * REF_FLOOR * WIN) {
            aec->scores[lag] = 0.0f;
            continue;
        }
        aec->scores[lag] = dot(aec->smic, ref, WIN) / (float) sqrt((double) aec->smic_energy * er);
    }
    aec->scan_lag = lag;
    if (lag > MAX_LAG) {
        end_scan(aec);
    }
}

/* Is the echo where the delay in use (or last session's) says? */
static void verify(JazzAec* aec) {
    const int from = clampi(aec->delay - VERIFY_HALF, 0, MAX_LAG);
    const int to = clampi(aec->delay + VERIFY_HALF, 0, MAX_LAG);
    int best = from, lag, heard = 0;
    float top = 0.0f;
    snapshot_for_verify(aec, from, to);
    for (lag = from; lag <= to; lag++) {
        /* vref starts at the reference `to` steps back: lag `to` is its start. */
        const float s = absf(correlate_snapshot(aec, to - from, lag - from));
        if (s > 0.0f) {
            heard = 1;
        }
        if (s > top) {
            top = s;
            best = lag;
        }
    }
    if (!heard) {
        return;                           /* nothing was played: no verdict */
    }
    if (aec->state != LOCKED) {
        /* Last session's delay: taken if the echo is clearly there, else a
           whole search decides. */
        if (top >= LOCK_SCORE) {
            aec->score = top;
            aec->hinted = 0;
            aec->state = LOCKED;
            aec->misses = 0;
        } else {
            start_scan(aec);
        }
        return;
    }
    aec->score = top;
    if (top < KEEP_SCORE) {
        /* Gone: the driver talking over it, or the playback moved. A whole
           search tells which, and finds the new delay at once. */
        aec->misses++;
        start_scan(aec);
        return;
    }
    aec->misses = 0;
    if (best < aec->delay - EARLIER_STEPS) {
        if (aec->earlier_seen && abs(best - aec->earlier_to) <= 2) {
            aec->delay = best;
            aec->earlier_seen = 0;
            aec->relocks++;
        } else {
            aec->earlier_seen = 1;
            aec->earlier_to = best;
        }
    } else {
        aec->earlier_seen = 0;
    }
}

/* Once per frame: a slice of a search, or the next search or check when due. */
static void track_delay(JazzAec* aec) {
    if (aec->scanning) {
        scan_slice(aec);
        return;
    }
    if ((int) (aec->dpos - aec->next_check) < 0) {
        return;
    }
    if (aec->candidate >= 0) {
        /* Found once: look again, on signal the first search did not see. */
        start_scan(aec);
        aec->next_check = aec->dpos + SEARCH_EVERY;
    } else if (aec->state == LOCKED || (aec->hinted && aec->delay >= 0)) {
        verify(aec);
        aec->next_check = aec->dpos + VERIFY_EVERY;
    } else {
        start_scan(aec);
        aec->next_check = aec->dpos + SEARCH_EVERY;
    }
}

void jazz_aec_process(JazzAec* aec, const int16_t* mic, const int16_t* ref, int16_t* out, int n) {
    int offset, i;
    if (!aec || n <= 0 || n % FRAME != 0) {
        if (out != mic && n > 0) {
            memmove(out, mic, (size_t) n * sizeof(int16_t));
        }
        return;
    }
    for (offset = 0; offset < n; offset += FRAME) {
        spx_int16_t far_frame[FRAME];
        spx_int16_t near_frame[FRAME];
        spx_int16_t clean[FRAME];
        float in_power = 0.0f, out_power = 0.0f, far_power = 0.0f;
        unsigned from;

        for (i = 0; i < FRAME; i++) {
            const float r = (float) ref[offset + i];
            const float m = (float) mic[offset + i];
            aec->sum_ref += r - 0.95f * aec->pre_ref;
            aec->sum_mic += m - 0.95f * aec->pre_mic;
            aec->pre_ref = r;
            aec->pre_mic = m;
            if (++aec->sum_n == DEC) {
                aec->dref[aec->dpos & (DRING - 1)] = aec->sum_ref;
                aec->dmic[aec->dpos & (DRING - 1)] = aec->sum_mic;
                aec->dpos++;
                aec->sum_ref = aec->sum_mic = 0.0f;
                aec->sum_n = 0;
            }
            aec->hist[aec->hist_pos & (HIST - 1)] = ref[offset + i];
            aec->hist_pos++;
            near_frame[i] = mic[offset + i];
            in_power += m * m;
        }

        track_delay(aec);
        if (aec->delay >= 0) {
            use_delay(aec);
        }
        if (aec->applied >= 0) {
            /* The reference of this frame, "applied" samples back. */
            from = aec->hist_pos - FRAME - (unsigned) aec->applied;
            for (i = 0; i < FRAME; i++) {
                far_frame[i] = aec->hist[(from + i) & (HIST - 1)];
                far_power += (float) far_frame[i] * (float) far_frame[i];
            }
            speex_echo_cancellation(aec->echo, near_frame, far_frame, clean);
            for (i = 0; i < FRAME; i++) {
                out_power += (float) clean[i] * (float) clean[i];
            }
        } else {
            /* No idea of the delay yet: nothing to take out. */
            memcpy(clean, near_frame, sizeof(clean));
            out_power = in_power;
        }
        aec->far_active = far_power > FRAME * 100.0f * 100.0f;
        if (aec->far_active) {
            aec->erle_in += ERLE_STEP * (in_power - aec->erle_in);
            aec->erle_out += ERLE_STEP * (out_power - aec->erle_out);
            aec->erle_hold -= ERLE_DECAY;
            if (aec->erle_out > 1.0f && aec->erle_in > aec->erle_out) {
                const float now = 10.0f * (float) log10((double) (aec->erle_in / aec->erle_out));
                if (now > aec->erle_hold) {
                    aec->erle_hold = now;
                }
            }
            if (aec->erle_hold < 0.0f) {
                aec->erle_hold = 0.0f;
            }
        }
        speex_preprocess_run(aec->post, clean);
        memcpy(out + offset, clean, sizeof(clean));
    }
}

void jazz_aec_get_stats(const JazzAec* aec, JazzAecStats* stats) {
    memset(stats, 0, sizeof(*stats));
    if (!aec) {
        stats->delay_ms = -1;
        return;
    }
    stats->delay_ms = aec->delay >= 0 ? aec->delay * 1000 / DRATE : -1;
    stats->locked = aec->state == LOCKED;
    stats->relocks = aec->relocks;
    stats->at_edge = aec->at_edge;
    stats->score_pct = clampi((int) (aec->score * 100.0f), 0, 100);
    stats->far_active = aec->far_active;
    stats->erle_db = clampi((int) (aec->erle_hold + 0.5f), 0, 99);
}
