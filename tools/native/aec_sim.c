/* Runs JazzPlay's echo canceller over raw PCM files, as AudioInput does in
   20 ms pieces: aec_sim mic.raw ref.raw out.raw [noise_db] [hint_ms] [-v]
   (16 kHz mono 16-bit). For tools/aec/honda_sim.py. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "aec.h"

int main(int argc, char** argv) {
    FILE *mic, *ref, *out;
    int16_t m[320], r[320], o[320];
    JazzAec* aec;
    JazzAecStats stats;
    long pieces = 0;
    int verbose = 0, last_delay = -2, i;
    clock_t start;
    if (argc < 4) {
        fprintf(stderr, "usage: aec_sim mic.raw ref.raw out.raw [noise_db] [hint_ms] [-v]\n");
        return 2;
    }
    for (i = 4; i < argc; i++) {
        if (!strcmp(argv[i], "-v")) {
            verbose = 1;
        }
    }
    mic = fopen(argv[1], "rb");
    ref = fopen(argv[2], "rb");
    out = fopen(argv[3], "wb");
    if (!mic || !ref || !out) {
        perror("open");
        return 1;
    }
    aec = jazz_aec_create(argc > 4 && argv[4][0] != '-' ? atoi(argv[4]) : 9);
    if (argc > 5 && argv[5][0] != '-') {
        jazz_aec_set_delay_hint(aec, atoi(argv[5]));
    }
    start = clock();
    while (fread(m, 2, 320, mic) == 320 && fread(r, 2, 320, ref) == 320) {
        jazz_aec_process(aec, m, r, o, 320);
        fwrite(o, 2, 320, out);
        pieces++;
        if (verbose) {
            jazz_aec_get_stats(aec, &stats);
            if (stats.delay_ms != last_delay || pieces % 250 == 0) {
                fprintf(stderr, "%6.2f s delay %d ms locked %d relocks %d score %d erle %d dB\n",
                        pieces * 0.02, stats.delay_ms, stats.locked, stats.relocks, stats.score_pct, stats.erle_db);
                last_delay = stats.delay_ms;
            }
        }
    }
    jazz_aec_get_stats(aec, &stats);
    fprintf(stderr, "%.1f s of audio in %.2f s of CPU; delay %d ms, locked %d, relocks %d, edge %d, score %d, erle %d dB\n",
            pieces * 0.02, (double) (clock() - start) / CLOCKS_PER_SEC, stats.delay_ms, stats.locked,
            stats.relocks, stats.at_edge, stats.score_pct, stats.erle_db);
    jazz_aec_destroy(aec);
    fclose(mic);
    fclose(ref);
    fclose(out);
    return 0;
}
