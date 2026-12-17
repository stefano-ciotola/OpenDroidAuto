/* Build configuration of the vendored speexdsp sources (JazzPlay).
   Written by hand: upstream generates it with configure. See README.md. */
#ifndef JAZZPLAY_SPEEXDSP_CONFIG_H
#define JAZZPLAY_SPEEXDSP_CONFIG_H

/* The Tegra 3 has VFPv3: the float build, with the library's own FFT. */
#define FLOATING_POINT 1
#define USE_SMALLFT 1

/* Nothing of it is exported from libjazzaec.so: only aec.c calls in. */
#define EXPORT __attribute__((visibility("hidden")))

#endif
