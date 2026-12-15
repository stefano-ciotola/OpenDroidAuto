#!/bin/bash
# Builds the OpenSSL that aasdk links, lib/armeabi-v7a/libcrypto.a and
# libssl.a plus include/openssl, from the official 1.1.1w release.
#
# Same features as the libraries it replaced (OpenSSL 1.1.1n, built by hand
# with no assembly at all): TLS 1.1 and 1.2 with RSA key exchange, no EC, no
# DH, no engines, no sockets. What changes is OpenSSL's ARM assembly for AES
# (with a NEON bit-sliced version for GCM's counter mode), GHASH, SHA-1/256/512
# and the Montgomery multiplication of RSA; the NEON versions are chosen at
# run time on CPUs that have NEON, as the Tegra 3 has. 1.1.1w is the last
# 1.1.1 release: the security fixes since 1.1.1n come with it.
#
# Usage: ANDROID_NDK_HOME=/path/to/ndk/17.2.4988734 ./build.sh
# .github/workflows/openssl.yml runs it, checks the result on an emulated
# Cortex-A9 (tools/native/openssl_check.sh) and commits it. The x86 libraries
# are not rebuilt: the app is built for armeabi-v7a only.
set -euo pipefail

VERSION=1.1.1w
SHA256=cf3098950cb4d853ad95c0841f1f9c6d3dc102dccfcacd521d93925208b76ac8
TAG=OpenSSL_${VERSION//./_}
URLS=(
    "https://github.com/openssl/openssl/releases/download/$TAG/openssl-$VERSION.tar.gz"
    "https://www.openssl.org/source/old/1.1.1/openssl-$VERSION.tar.gz"
    "https://www.openssl.org/source/openssl-$VERSION.tar.gz"
)
# What the earlier libraries had switched off (their include/openssl/opensslconf.h).
FEATURES=(no-bf no-camellia no-cast no-dh no-dsa no-ec no-idea no-md4 no-mdc2 no-rc2 no-rc4
          no-rmd160 no-seed no-sm2 no-srp no-whirlpool no-afalgeng no-dtls no-sock no-engine
          no-tls1 no-tls1_3 no-ui-console no-srtp no-rfc3779 no-dynamic-engine)

here=$(cd "$(dirname "$0")" && pwd)
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to NDK r17 (17.2.4988734)}"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

fetched=
for url in "${URLS[@]}"; do
    if curl -fsSL --retry 3 -o "$work/openssl.tar.gz" "$url"; then
        fetched=$url
        break
    fi
done
[ -n "$fetched" ] || { echo "could not download openssl-$VERSION" >&2; exit 1; }
echo "$SHA256  $work/openssl.tar.gz" | sha256sum -c -
tar -xzf "$work/openssl.tar.gz" -C "$work"
cd "$work/openssl-$VERSION"

# The NDK's gcc, as for the earlier libraries: OpenSSL takes it when no NDK
# clang is on PATH. armeabi-v7a code; NEON only behind the run-time probe.
export PATH="$ANDROID_NDK_HOME/toolchains/arm-linux-androideabi-4.9/prebuilt/linux-x86_64/bin:$PATH"
./Configure android-arm -D__ANDROID_API__=15 -march=armv7-a -mfloat-abi=softfp -mfpu=vfpv3-d16 \
    "${FEATURES[@]}"
make -j"$(nproc)" build_libs

# The same features as the libraries it replaces, assembly apart.
features() {
    grep -E '^# *define OPENSSL_NO_' "$1" | sed -E 's/^# *define OPENSSL_NO_//' | grep -vx ASM | sort
}
if ! diff <(features "$here/include/openssl/opensslconf.h") <(features include/openssl/opensslconf.h); then
    echo "the features differ from the libraries this replaces (<: before, >: now)" >&2
    exit 1
fi
if grep -q 'define OPENSSL_NO_ASM' include/openssl/opensslconf.h; then
    echo "built without assembly" >&2
    exit 1
fi

mkdir -p "$here/lib/armeabi-v7a"
cp libcrypto.a libssl.a "$here/lib/armeabi-v7a/"
rm -rf "$here/include/openssl"
cp -RL include/openssl "$here/include/"
strings -a libcrypto.a | grep -m1 '^compiler: ' || true
echo "built OpenSSL $VERSION from $fetched"
