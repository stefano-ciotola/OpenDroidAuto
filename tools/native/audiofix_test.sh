#!/bin/bash
# Builds and runs the host test of the library that frees a recording stuck in
# the Honda's sound server (common/src/main/cpp/audiofix): the real source
# against a stand-in libmedia.so, with the address and undefined-behaviour
# sanitizers. Also checks that the library exports its JNI entry point.
# Usage: tools/native/audiofix_test.sh
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
source="$root/common/src/main/cpp/audiofix/audiofix_jni.c"
test="$root/tools/native/audiofix_test.c"
out="${TMPDIR:-/tmp}/audiofix_test"
rm -rf "$out" && mkdir -p "$out"
java_home=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}
includes=(-I"$java_home/include" -I"$java_home/include/linux")
cc=${CC:-cc}
"$cc" -std=gnu99 -Wall -Wextra -Werror -fsyntax-only "${includes[@]}" "$source" "$test"
# The stand-in for the Honda's libmedia.so, under the name the source asks for.
"$cc" -std=gnu99 -shared -fPIC -DFAKE_MEDIA "$test" -o "$out/libmedia.so"
# The library as the app builds it (hidden visibility): only the JNI function may show.
"$cc" -std=gnu99 -shared -fPIC -Os -fvisibility=hidden "${includes[@]}" "$source" -ldl -o "$out/libjazzaudiofix.so"
exported=$(nm -D --defined-only "$out/libjazzaudiofix.so" | awk '$2 == "T" {print $3}' | grep -v '^_\(init\|fini\)$' || true)
if [ "$exported" != "Java_it_smg_libs_common_AudioServerRepair_nativeReleaseInputs" ]; then
    echo "unexpected exports: $exported"
    exit 1
fi
"$cc" -std=gnu99 -O1 -g -fsanitize=address,undefined -fno-sanitize-recover=undefined -fno-omit-frame-pointer \
    "${includes[@]}" "$test" "$source" -L"$out" -lmedia -ldl -o "$out/test"
LD_LIBRARY_PATH="$out" "$out/test"
