#!/bin/bash
# Builds and runs the host test of the echo canceller (tools/native/aec_test.c):
# first with the address and undefined-behaviour sanitizers, then, with
# --bench, an optimised build that prints how fast it runs.
# Usage: tools/native/aec_test.sh [--bench | --matrix]
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
aec="$root/common/src/main/cpp/aec"
out="${TMPDIR:-/tmp}/aec_test"
sources=("$root/tools/native/aec_test.c" "$aec/aec.c"
    "$aec/speexdsp/mdf.c" "$aec/speexdsp/preprocess.c" "$aec/speexdsp/fftwrap.c"
    "$aec/speexdsp/smallft.c" "$aec/speexdsp/filterbank.c")
flags=(-std=gnu99 -DHAVE_CONFIG_H -I"$aec" -I"$aec/speexdsp")
# Our own two files with every warning on; speexdsp is taken as it is.
"${CC:-cc}" "${flags[@]}" -Wall -Wextra -Werror -fsyntax-only "$aec/aec.c" "$root/tools/native/aec_test.c"
"${CC:-cc}" "${flags[@]}" -O1 -g -fsanitize=address,undefined -fno-sanitize-recover=undefined \
    -fno-omit-frame-pointer -w "${sources[@]}" -lm -o "$out"
"$out"
if [ "${1:-}" = "--bench" ] || [ "${1:-}" = "--matrix" ]; then
    "${CC:-cc}" "${flags[@]}" -O2 -w "${sources[@]}" -lm -o "$out-bench"
    "$out-bench" "$1"
fi
