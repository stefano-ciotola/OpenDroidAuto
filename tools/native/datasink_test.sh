#!/bin/bash
# Builds and runs the host test of aasdk's DataSink (tools/native/datasink_test.cpp).
# Usage: tools/native/datasink_test.sh [--bench]
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
src="$root/aasdk/src/main/cpp/libaasdk-jni"
out="${TMPDIR:-/tmp}/datasink_test"
"${CXX:-c++}" -std=c++14 -O2 \
    -I"$src" -I"$root/aasdk/src/main/cpp/libs/boost/include" \
    "$root/tools/native/datasink_test.cpp" \
    "$src/transport/DataSink.cpp" "$src/common/Data.cpp" "$src/error/Error.cpp" \
    -o "$out"
"$out" "$@"
