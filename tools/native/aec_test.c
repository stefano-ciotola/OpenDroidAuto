/*
 * Host test of JazzPlay's echo canceller (common/src/main/cpp/aec): made-up
 * signals shaped like a call in the car - the far end's voice played by
 * JazzPlay, its echo in the microphone a few hundred ms later through a short
 * room response, road noise, the driver talking - and what the canceller has
 * to do with them. Built and run by tools/native/aec_test.sh, with the
 * sanitizers; `--bench` prints how fast it runs instead.
 *
 * tools/aec/honda_sim.py does the same with more scenarios and finer scores,
 * for tuning; this one is the gate.
 */
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "aec.h"

#define RATE JAZZ_AEC_RATE
#define PIECE 320 /* AudioInput's 20 ms */

static int failures;

#define CHECK(condition, ...) \
    do { \
        if (!(condition)) { \
            failures++; \
            printf("  FAILED %s:%d: ", __FILE__, __LINE__); \
            printf(__VA_ARGS__); \
            printf("\n"); \
        } \
    } while (0)

/* A small generator of its own: the same numbers on every machine. */
static unsigned long long seed_state;

static void seed(unsigned long long value) {
    seed_state = value * 2862933555777941757ULL + 3037000493ULL;
}

static double uniform(void) {
    seed_state = seed_state * 6364136223846793005ULL + 1442695040888963407ULL;
    return (double) ((seed_state >> 11) & 0xFFFFFFFFFFFFFULL) / (double) 0x10000000000000ULL;
}

static double between(double low, double high) {
    return low + (high - low) * uniform();
}

static double gauss(void) {
    double sum = 0.0;
    int i;
    for (i = 0; i < 12; i++) {
        sum += uniform();
    }
    return sum - 6.0;
}

/* Two-pole resonator, a formant. */
typedef struct {
    double a1, a2, gain, y1, y2;
} Resonator;

static void resonator(Resonator* r, double frequency, double bandwidth) {
    const double radius = exp(-M_PI * bandwidth / RATE);
    r->a1 = -2.0 * radius * cos(2.0 * M_PI * frequency / RATE);
    r->a2 = radius * radius;
    r->gain = 1.0 - radius;
    r->y1 = r->y2 = 0.0;
}

static double resonate(Resonator* r, double x) {
    const double y = r->gain * x - r->a1 * r->y1 - r->a2 * r->y2;
    r->y2 = r->y1;
    r->y1 = y;
    return y;
}

/*
 * Something like speech: sentences of syllables, each a train of pitch pulses
 * through three formants or a hiss, with pauses between them. Peak 1.
 */
static double* voice(int samples, double pitch_low, double pitch_high, double talk_ratio) {
    double* out = (double*) calloc((size_t) samples, sizeof(double));
    int t = (int) (between(0.1, 0.5) * RATE);
    double peak = 1e-9;
    int i;
    while (t < samples) {
        const double pitch = between(pitch_low, pitch_high);
        int syllables = 4 + (int) (uniform() * 9.0);
        while (syllables-- > 0) {
            const int length = (int) (between(0.08, 0.28) * RATE);
            const int voiced = uniform() < 0.78;
            const double level = between(0.5, 1.0);
            Resonator f1, f2, f3;
            double phase = 0.0, syllable_peak = 1e-9;
            if (t + length >= samples) {
                break;
            }
            resonator(&f1, voiced ? between(300, 800) : between(2500, 5500), voiced ? 90 : 1500);
            resonator(&f2, between(900, 2300), 120);
            resonator(&f3, between(2400, 3400), 180);
            for (i = 0; i < length; i++) {
                const double rise = fmin(1.0, 6.0 * i / length);
                const double fall = fmin(1.0, 4.0 * (length - i) / length);
                double value;
                if (voiced) {
                    const double f = pitch * (1.05 - 0.15 * i / length) * (1.0 + 0.01 * gauss());
                    double pulse = 0.02 * gauss();
                    phase += f / RATE;
                    if (phase >= 1.0) {
                        phase -= 1.0;
                        pulse += 1.0;
                    }
                    value = resonate(&f1, pulse) + 0.6 * resonate(&f2, pulse) + 0.3 * resonate(&f3, pulse);
                } else {
                    value = 0.25 * resonate(&f1, gauss());
                }
                out[t + i] = value * rise * fall;
                if (fabs(out[t + i]) > syllable_peak) {
                    syllable_peak = fabs(out[t + i]);
                }
            }
            for (i = 0; i < length; i++) {
                out[t + i] *= level / syllable_peak;
            }
            t += length + (int) (between(0.0, 0.07) * RATE);
        }
        t += (int) ((uniform() < talk_ratio ? between(0.3, 1.2) : between(1.5, 3.5)) * RATE);
    }
    for (i = 0; i < samples; i++) {
        if (fabs(out[i]) > peak) {
            peak = fabs(out[i]);
        }
    }
    for (i = 0; i < samples; i++) {
        out[i] /= peak;
    }
    return out;
}

/* Speaker to microphone in a car: the direct sound, a few reflections off
   the glass, a short tail; nothing very low (small speaker). Energy 1. */
#define ROOM 960 /* 60 ms */

static void room(double* h) {
    const int direct = 40;
    double energy = 0.0, previous = 0.0;
    int i;
    memset(h, 0, ROOM * sizeof(double));
    h[direct] = 1.0;
    for (i = 0; i < 6; i++) {
        h[direct + (int) (between(0.5, 12.0) * RATE / 1000)] += between(-0.6, 0.6);
    }
    for (i = direct; i < ROOM; i++) {
        h[i] += 0.35 * gauss() * exp(-6.9 * i / (0.07 * RATE));
    }
    for (i = 0; i < ROOM; i++) {
        const double value = h[i];
        h[i] = value - 0.93 * previous;
        previous = value;
    }
    for (i = 0; i < ROOM; i++) {
        energy += h[i] * h[i];
    }
    for (i = 0; i < ROOM; i++) {
        h[i] /= sqrt(energy);
    }
}

static double rms(const double* x, int from, int to) {
    double sum = 0.0;
    int i, count = 0;
    for (i = from; i < to; i++) {
        if (x[i] != 0.0) {
            sum += x[i] * x[i];
            count++;
        }
    }
    return count ? sqrt(sum / count) : 0.0;
}

typedef struct {
    int samples;
    int16_t* ref;  /* what JazzPlay played */
    int16_t* mic;  /* what the microphone heard */
    int16_t* out;  /* what the canceller made of it */
    double* echo;  /* the parts of mic, full scale 1 */
    double* near;
    double* noise;
} Call;

typedef struct {
    int seconds;
    int delay_ms;
    int jump_at_s;      /* 0: no jump */
    int jump_delay_ms;
    double echo_db;     /* echo against the driver's voice at the microphone */
    double snr_db;      /* the driver's voice against the noise */
    int far;            /* the far end talks */
    int near_from_s;    /* the driver talks from here; -1 never */
    int other_playing;  /* the car plays something JazzPlay did not */
} Scene;

static int16_t to_pcm(double value) {
    const double scaled = value * 32767.0;
    return (int16_t) (scaled > 32767.0 ? 32767 : scaled < -32768.0 ? -32768 : lrint(scaled));
}

static Call make_call(const Scene* scene, unsigned long long seed_value) {
    const double near_level = 0.12;
    const int n = scene->seconds * RATE;
    Call call;
    double h[ROOM];
    double* far;
    double* heard;
    double* pushed;
    double* played;
    double level, low = 0.0;
    int i, k;
    seed(seed_value);
    call.samples = n;
    call.ref = (int16_t*) calloc((size_t) n, sizeof(int16_t));
    call.mic = (int16_t*) calloc((size_t) n, sizeof(int16_t));
    call.out = (int16_t*) calloc((size_t) n, sizeof(int16_t));
    call.echo = (double*) calloc((size_t) n, sizeof(double));
    call.noise = (double*) calloc((size_t) n, sizeof(double));
    far = scene->far ? voice(n, 95, 150, 0.6) : (double*) calloc((size_t) n, sizeof(double));
    heard = scene->other_playing ? voice(n, 95, 150, 0.6) : far;
    call.near = scene->near_from_s >= 0 ? voice(n, 150, 230, 0.45) : (double*) calloc((size_t) n, sizeof(double));
    for (i = 0; i < n && scene->near_from_s > 0 && i < scene->near_from_s * RATE; i++) {
        call.near[i] = 0.0;
    }
    level = rms(call.near, 0, n);
    for (i = 0; i < n && level > 0.0; i++) {
        call.near[i] *= near_level / level;
    }
    room(h);
    /* The speaker pushed a little (tanh), then the room. */
    pushed = (double*) calloc((size_t) n, sizeof(double));
    played = (double*) calloc((size_t) n, sizeof(double));
    for (i = 0; i < n; i++) {
        pushed[i] = tanh(0.8 * heard[i]) / tanh(0.8);
    }
    for (i = 0; i < n; i++) {
        double sum = 0.0;
        const int taps = i + 1 < ROOM ? i + 1 : ROOM;
        const double* newest = pushed + i;
        for (k = 0; k < taps; k++) {
            sum += newest[-k] * h[k];
        }
        played[i] = sum;
    }
    free(pushed);
    level = rms(played, 0, n);
    for (i = 0; i < n; i++) {
        const int delay_ms = scene->jump_at_s > 0 && i >= scene->jump_at_s * RATE ? scene->jump_delay_ms : scene->delay_ms;
        const int from = i - delay_ms * (RATE / 1000);
        call.echo[i] = from >= 0 && level > 0.0 ? played[from] / level * near_level * pow(10.0, scene->echo_db / 20.0) : 0.0;
    }
    /* Road and engine: mostly low, a little hiss. */
    for (i = 0; i < n; i++) {
        low = 0.995 * low + gauss();
        call.noise[i] = low / 10.0 + 0.12 * gauss();
    }
    level = rms(call.noise, 0, n);
    for (i = 0; i < n; i++) {
        call.noise[i] *= near_level * pow(10.0, -scene->snr_db / 20.0) / level;
        call.ref[i] = to_pcm(0.5 * far[i]);
        call.mic[i] = to_pcm(call.echo[i] + call.near[i] + call.noise[i]);
    }
    free(played);
    if (heard != far) {
        free(heard);
    }
    free(far);
    return call;
}

static void free_call(Call* call) {
    free(call->ref);
    free(call->mic);
    free(call->out);
    free(call->echo);
    free(call->near);
    free(call->noise);
}

/* Runs the canceller over the call in AudioInput's pieces. */
static JazzAecStats run(Call* call, int hint_ms) {
    JazzAec* aec = jazz_aec_create(6);
    JazzAecStats stats;
    int at;
    if (hint_ms >= 0) {
        jazz_aec_set_delay_hint(aec, hint_ms);
    }
    for (at = 0; at + PIECE <= call->samples; at += PIECE) {
        jazz_aec_process(aec, call->mic + at, call->ref + at, call->out + at, PIECE);
    }
    jazz_aec_get_stats(aec, &stats);
    jazz_aec_destroy(aec);
    return stats;
}

/*
 * Over 20 ms stretches from..to (seconds) where the echo is there and the
 * driver is not talking (far_only), or the other way round: the level of the
 * output against the microphone's, dB. The output is 10 ms late.
 */
static double change_db(const Call* call, int from_s, int to_s, int far_only) {
    double in = 0.0, out = 0.0;
    int at, i, used = 0;
    for (at = from_s * RATE; at + PIECE + JAZZ_AEC_FRAME <= to_s * RATE && at + PIECE + JAZZ_AEC_FRAME <= call->samples; at += PIECE) {
        const double echo = rms(call->echo, at, at + PIECE);
        const double near = rms(call->near, at, at + PIECE);
        const int echo_on = echo > 0.003;
        const int near_on = near > 0.003;
        if (far_only ? (!echo_on || near_on) : (echo_on || !near_on)) {
            continue;
        }
        for (i = 0; i < PIECE; i++) {
            in += (double) call->mic[at + i] * call->mic[at + i];
            out += (double) call->out[at + i + JAZZ_AEC_FRAME] * call->out[at + i + JAZZ_AEC_FRAME];
        }
        used++;
    }
    if (used < 10) {
        return 0.0;
    }
    return 10.0 * log10((out + 1.0) / (in + 1.0));
}

static void test_typical_call(void) {
    const Scene scene = {40, 380, 0, 0, 0.0, 18.0, 1, 8, 0};
    Call call = make_call(&scene, 1);
    const JazzAecStats stats = run(&call, -1);
    const double echo = change_db(&call, 10, 40, 1);
    const double voice_kept = change_db(&call, 10, 40, 0);
    printf("typical call: delay %d ms (380), locked %d, relocks %d, echo %.1f dB, driver's voice %.1f dB, erle %d dB\n",
           stats.delay_ms, stats.locked, stats.relocks, echo, voice_kept, stats.erle_db);
    CHECK(stats.locked, "the delay was not found");
    CHECK(abs(stats.delay_ms - 380) <= 12, "delay %d ms, 380 expected", stats.delay_ms);
    CHECK(stats.relocks == 0, "%d relocks on a steady delay", stats.relocks);
    CHECK(echo <= -15.0, "only %.1f dB of the echo taken out", echo);
    CHECK(voice_kept >= -2.0, "the driver's voice lost %.1f dB", voice_kept);
    CHECK(stats.erle_db >= 6, "the statistics say %d dB", stats.erle_db);
    free_call(&call);
}

/* The Honda recordings of 17 December peaked around -34 to -46 dB.
 * Exercise quiet input and simultaneous speech. Measure the component of
 * the output correlated with the driver, so residual echo cannot count as
 * preserved speech. The preprocessor adds a 10 ms frame of latency. */
static void test_quiet_double_talk(int delay, int seed_value, double scale, double snr) {
    const Scene scene = {40, delay, 0, 0, 0.0, snr, 1, 8, 0};
    Call call = make_call(&scene, seed_value);
    double before = 0.0, after = 0.0;
    int i, at, peak = 0;
    for (i = 0; i < call.samples; ++i) {
        call.mic[i] = to_pcm(scale * (call.near[i] + call.echo[i] + call.noise[i]));
        if (abs(call.mic[i]) > peak) peak = abs(call.mic[i]);
        /* AudioInput applies the first 12 dB in Q12 before Speex. */
        call.mic[i] = (int16_t) floor(call.mic[i] * 16306.0 / 4096.0);
    }
    const JazzAecStats stats = run(&call, -1);
    for (at = 10 * RATE; at + PIECE + JAZZ_AEC_FRAME <= call.samples; at += PIECE) {
        if (rms(call.near, at, at + PIECE) < 0.003 || rms(call.echo, at, at + PIECE) < 0.003) continue;
        for (i = at; i < at + PIECE; ++i) {
            before += call.near[i] * call.mic[i];
            after += call.near[i] * call.out[i + JAZZ_AEC_FRAME];
        }
    }
    const double voice = 20 * log10(fabs(after / before));
    const double echo = change_db(&call, 10, 40, 1);
    printf("delay=%d snr=%.0f seed=%d ", delay, snr, seed_value);
    printf("quiet call: peak %.1f dBFS, delay %d ms, echo alone %.1f dB, driver during double talk %.1f dB\n",
           20 * log10(peak / 32768.0), stats.delay_ms, echo, voice);
    CHECK(stats.locked && abs(stats.delay_ms - delay) <= 12, "quiet input delay %d", stats.delay_ms);
    CHECK(echo <= -12.0, "quiet input echo %.1f dB", echo);
    CHECK(before > 0 && voice >= -3.0 && voice <= 2.0, "driver during double talk %.1f dB", voice);
    free_call(&call);
}

static void test_delay_from_last_time(void) {
    const Scene scene = {12, 380, 0, 0, 0.0, 18.0, 1, -1, 0};
    Call call = make_call(&scene, 2);
    Call again = make_call(&scene, 2);
    const JazzAecStats cold = run(&call, -1);
    const JazzAecStats hinted = run(&again, 380);
    const double cold_start = change_db(&call, 0, 4, 1);
    const double hinted_start = change_db(&again, 0, 4, 1);
    printf("delay known from last time: first 4 s echo %.1f dB, without it %.1f dB\n", hinted_start, cold_start);
    CHECK(cold.locked && hinted.locked, "not locked (%d, %d)", cold.locked, hinted.locked);
    CHECK(abs(hinted.delay_ms - 380) <= 12, "delay %d ms with the hint", hinted.delay_ms);
    CHECK(hinted_start <= cold_start + 0.5, "the hint made the start worse: %.1f against %.1f dB", hinted_start, cold_start);
    free_call(&call);
    free_call(&again);
}

static void test_wrong_hint(void) {
    const Scene scene = {20, 380, 0, 0, 0.0, 18.0, 1, -1, 0};
    Call call = make_call(&scene, 3);
    const JazzAecStats stats = run(&call, 150);
    const double echo = change_db(&call, 10, 20, 1);
    printf("wrong delay from last time: delay %d ms (380), echo %.1f dB\n", stats.delay_ms, echo);
    CHECK(stats.locked && abs(stats.delay_ms - 380) <= 12, "delay %d ms, locked %d", stats.delay_ms, stats.locked);
    CHECK(echo <= -15.0, "only %.1f dB of the echo taken out", echo);
    free_call(&call);
}

static void test_playback_moves(void) {
    /* An underrun: the AudioTrack's buffer empties and the same sound comes out sooner. */
    const Scene scene = {45, 390, 20, 170, 0.0, 18.0, 1, -1, 0};
    Call call = make_call(&scene, 4);
    const JazzAecStats stats = run(&call, -1);
    const double before = change_db(&call, 10, 20, 1);
    const double after = change_db(&call, 30, 45, 1);
    printf("playback moves 390 -> 170 ms: delay %d ms, relocks %d, echo %.1f dB before, %.1f dB from 10 s after\n",
           stats.delay_ms, stats.relocks, before, after);
    CHECK(stats.locked && abs(stats.delay_ms - 170) <= 12, "delay %d ms, locked %d", stats.delay_ms, stats.locked);
    CHECK(stats.relocks >= 1 && stats.relocks <= 3, "%d relocks for one move", stats.relocks);
    CHECK(before <= -15.0, "before: only %.1f dB", before);
    CHECK(after <= -12.0, "after: only %.1f dB", after);
    free_call(&call);
}

static void test_short_and_long_delays(void) {
    const int delays[] = {70, 700};
    int i;
    for (i = 0; i < 2; i++) {
        const Scene scene = {25, 0, 0, 0, 0.0, 18.0, 1, -1, 0};
        Scene with_delay = scene;
        Call call;
        JazzAecStats stats;
        double echo;
        with_delay.delay_ms = delays[i];
        call = make_call(&with_delay, 5 + (unsigned) i);
        stats = run(&call, -1);
        echo = change_db(&call, 10, 25, 1);
        printf("delay %d ms: found %d ms, echo %.1f dB\n", delays[i], stats.delay_ms, echo);
        CHECK(stats.locked && abs(stats.delay_ms - delays[i]) <= 12, "delay %d ms, locked %d", stats.delay_ms, stats.locked);
        CHECK(echo <= -15.0, "only %.1f dB of the echo taken out", echo);
        free_call(&call);
    }
}

static void test_nobody_on_the_line(void) {
    /* Siri listening: nothing is played, the driver talks. */
    const Scene scene = {15, 380, 0, 0, 0.0, 18.0, 0, 0, 0};
    Call call = make_call(&scene, 7);
    const JazzAecStats stats = run(&call, -1);
    const double voice_kept = change_db(&call, 1, 15, 0);
    printf("nothing played: delay %d ms, locked %d, driver's voice %.1f dB\n", stats.delay_ms, stats.locked, voice_kept);
    CHECK(!stats.locked && stats.delay_ms == -1, "a delay with nothing played: %d ms", stats.delay_ms);
    CHECK(voice_kept >= -1.5, "the driver's voice lost %.1f dB", voice_kept);
    free_call(&call);
}

static void test_something_else_playing(void) {
    /* The speakers play what JazzPlay did not (another source): nothing of
       it can be taken out, and the driver's voice has to stay. */
    const Scene scene = {30, 380, 0, 0, 0.0, 18.0, 1, 0, 1};
    Call call = make_call(&scene, 8);
    const JazzAecStats stats = run(&call, -1);
    double in = 0.0, out = 0.0;
    int i;
    for (i = RATE; i + JAZZ_AEC_FRAME < call.samples; i++) {
        in += (double) call.mic[i] * call.mic[i];
        out += (double) call.out[i + JAZZ_AEC_FRAME] * call.out[i + JAZZ_AEC_FRAME];
    }
    printf("unrelated sound: delay %d ms, locked %d, relocks %d, level %.1f dB\n",
           stats.delay_ms, stats.locked, stats.relocks, 10.0 * log10(out / in));
    CHECK(10.0 * log10(out / in) >= -2.0, "the microphone lost %.1f dB to an echo that is not there", 10.0 * log10(out / in));
    CHECK(stats.erle_db <= 4, "the statistics claim %d dB of echo taken out", stats.erle_db);
    free_call(&call);
}

static void test_odd_sizes(void) {
    JazzAec* aec = jazz_aec_create(6);
    JazzAecStats stats;
    int16_t mic[PIECE + 7], ref[PIECE + 7], out[PIECE + 7];
    int i;
    for (i = 0; i < PIECE + 7; i++) {
        mic[i] = (int16_t) (i * 37 - 4000);
        ref[i] = (int16_t) (4000 - i * 11);
        out[i] = 0;
    }
    /* Not whole frames: copied through, nothing else touched. */
    jazz_aec_process(aec, mic, ref, out, PIECE + 7);
    CHECK(memcmp(mic, out, sizeof(mic)) == 0, "an odd size was not copied through");
    jazz_aec_process(aec, mic, ref, out, 0);
    jazz_aec_process(NULL, mic, ref, out, PIECE);
    CHECK(memcmp(mic, out, PIECE * sizeof(int16_t)) == 0, "no canceller: not copied through");
    /* In place. */
    jazz_aec_process(aec, mic, ref, mic, PIECE);
    jazz_aec_set_delay_hint(aec, -5);
    jazz_aec_set_delay_hint(aec, 100000);
    jazz_aec_get_stats(aec, &stats);
    CHECK(stats.delay_ms <= 900, "a hint past the longest delay: %d ms", stats.delay_ms);
    jazz_aec_get_stats(NULL, &stats);
    CHECK(stats.delay_ms == -1 && !stats.locked, "statistics of no canceller");
    jazz_aec_destroy(aec);
    jazz_aec_destroy(NULL);
    jazz_aec_set_delay_hint(NULL, 10);
    printf("odd sizes and missing arguments: ok\n");
}

static void test_loud_and_silent(void) {
    /* Full-scale square waves and digital silence: no overflow, no NaN (the
       sanitizers watch), and silence stays silence. */
    JazzAec* aec = jazz_aec_create(30);
    int16_t mic[PIECE], ref[PIECE], out[PIECE];
    int piece, i, loud = 0;
    for (piece = 0; piece < 400; piece++) {
        for (i = 0; i < PIECE; i++) {
            const int high = ((piece * PIECE + i) / 40) % 2;
            ref[i] = piece < 200 ? (high ? 32767 : -32768) : 0;
            mic[i] = piece < 200 ? (high ? -32768 : 32767) : 0;
        }
        jazz_aec_process(aec, mic, ref, out, PIECE);
        if (piece >= 300) {
            for (i = 0; i < PIECE; i++) {
                if (out[i] > 8 || out[i] < -8) {
                    loud++;
                }
            }
        }
    }
    CHECK(loud == 0, "%d samples of sound out of silence", loud);
    jazz_aec_destroy(aec);
    printf("full scale, then silence: ok\n");
}

static void bench(void) {
    const Scene scene = {60, 380, 0, 0, 0.0, 18.0, 1, 8, 0};
    Call call = make_call(&scene, 1);
    const clock_t start = clock();
    double seconds;
    run(&call, -1);
    seconds = (double) (clock() - start) / CLOCKS_PER_SEC;
    printf("60 s of call in %.2f s: %.0f times faster than it is spoken on this machine\n", seconds, 60.0 / seconds);
    free_call(&call);
}

int main(int argc, char** argv) {
    if (argc > 1 && !strcmp(argv[1], "--matrix")) {
        const int delays[] = {70, 190, 380, 700};
        for (int seed_value = 1; seed_value <= 3; seed_value++) {
            for (int d = 0; d < 4; d++) {
                for (int divisor = 128; divisor <= 512; divisor *= 2) {
                    for (int snr = 6; snr <= 18; snr += 12) {
                        test_quiet_double_talk(delays[d], seed_value, 1.0 / divisor, snr);
                    }
                }
            }
        }
        return failures ? 1 : 0;
    }
    if (argc > 1 && !strcmp(argv[1], "--bench")) {
        bench();
        return 0;
    }
    test_odd_sizes();
    test_loud_and_silent();
    test_nobody_on_the_line();
    test_typical_call();
    test_quiet_double_talk(380, 1, 1.0 / 256, 18.0);
    test_delay_from_last_time();
    test_wrong_hint();
    test_playback_moves();
    test_short_and_long_delays();
    test_something_else_playing();
    if (failures) {
        printf("%d check(s) FAILED\n", failures);
        return 1;
    }
    printf("all echo canceller checks passed\n");
    return 0;
}
