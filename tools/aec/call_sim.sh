#!/bin/bash
# Builds the echo canceller for this PC (as a JNI library) and runs
# tools/aec/CallSim.java over a run folder made by honda_sim.py.
# Usage: tools/aec/call_sim.sh RUN_DIR [steady|stall|jitter|music48]
# Needs a JDK, a C compiler and the app's classes compiled somewhere:
#   CLASSES=dir-with-compiled-app-classes (default: app/build/intermediates/javac/release/classes)
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
aec="$root/common/src/main/cpp/aec"
work="${TMPDIR:-/tmp}/call_sim"
classes="${CLASSES:-$root/app/build/intermediates/javac/release/classes}"
jdk=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
mkdir -p "$work/classes"
"${CC:-cc}" -O2 -shared -fPIC -w -DHAVE_CONFIG_H -I"$aec" -I"$aec/speexdsp" -I"$jdk/include" -I"$jdk/include/linux" \
    "$aec/aec.c" "$aec/aec_jni.c" "$aec/speexdsp/mdf.c" "$aec/speexdsp/preprocess.c" \
    "$aec/speexdsp/fftwrap.c" "$aec/speexdsp/smallft.c" "$aec/speexdsp/filterbank.c" -lm -o "$work/libjazzaec.so"
javac -proc:none -encoding UTF-8 -classpath "$classes" -d "$work/classes" "$root/tools/aec/CallSim.java"
java -Djava.library.path="$work" -classpath "$work/classes:$classes" it.smg.hu.projection.CallSim "$@"
