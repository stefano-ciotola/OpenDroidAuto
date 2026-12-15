#!/bin/bash
# Builds tools/native/openssl_check.c for armeabi-v7a against aasdk's OpenSSL
# and runs it under qemu as a Cortex-A9, the Tegra 3's core; openssl_check.py
# compares its answers with ones computed here.
# Needs ANDROID_NDK_HOME (NDK r17), qemu-arm-static and Python's cryptography.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
ssl="$root/aasdk/src/main/cpp/libs/openssl"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to NDK r17 (17.2.4988734)}"
cc="$ANDROID_NDK_HOME/toolchains/arm-linux-androideabi-4.9/prebuilt/linux-x86_64/bin/arm-linux-androideabi-gcc"

# The oldest platform with a static libc: at API 15 there is no getauxval, so
# OpenSSL finds NEON with its SIGILL probe, as on the Honda's Android 4.0.
platform=
for api in 15 16 17 18 19 21; do
    if [ -f "$ANDROID_NDK_HOME/platforms/android-$api/arch-arm/usr/lib/libc.a" ]; then
        platform="$ANDROID_NDK_HOME/platforms/android-$api/arch-arm"
        break
    fi
done
[ -n "$platform" ] || { echo "no static libc in $ANDROID_NDK_HOME/platforms" >&2; exit 1; }
echo "static libc from $platform"

out="${TMPDIR:-/tmp}/openssl_check_arm"
"$cc" --sysroot="$platform" \
    -isystem "$ANDROID_NDK_HOME/sysroot/usr/include/arm-linux-androideabi" \
    -isystem "$ANDROID_NDK_HOME/sysroot/usr/include" \
    -D__ANDROID_API__=15 -march=armv7-a -mfloat-abi=softfp -mfpu=vfpv3-d16 -O2 -std=gnu99 -static \
    -I"$ssl/include" "$root/tools/native/openssl_check.c" \
    "$ssl/lib/armeabi-v7a/libssl.a" "$ssl/lib/armeabi-v7a/libcrypto.a" -o "$out"
python3 "$root/tools/native/openssl_check.py" "$out" qemu-arm-static -cpu cortex-a9
