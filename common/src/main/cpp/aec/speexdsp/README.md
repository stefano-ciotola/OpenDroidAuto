# speexdsp (part of it)

The echo canceller and its post-filter from [speexdsp](https://gitlab.xiph.org/xiph/speexdsp)
(Xiph.Org, BSD 3-clause: see `COPYING`), used by `../aec.c`.

- Source: `xiph/speexdsp`, commit `7a158783df74efe7c2d1c6ee8363c1e695c71226` (5 July 2025).
- Copied unchanged from `libspeexdsp/`: `mdf.c` (the adaptive filter), `preprocess.c`
  (residual echo and noise suppression), `fftwrap.c`, `smallft.c`, `filterbank.c` and the
  headers they include; from `include/speex/`: `speex_echo.h`, `speex_preprocess.h`,
  `speexdsp_types.h`.
- Written here, because upstream generates them with `configure`:
  `config.h` (float build, the library's own FFT, nothing exported) and
  `speex/speexdsp_config_types.h` (the integer types from `stdint.h`).

Nothing else of the library is built: no resampler, no jitter buffer, no fixed-point code.

To update: copy the same files from a newer commit, run `tools/native/aec_test.sh` and
`tools/aec/honda_sim.py` (see the header of each), and change the commit above.
