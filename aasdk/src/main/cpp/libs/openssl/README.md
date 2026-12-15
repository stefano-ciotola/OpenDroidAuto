# OpenSSL for aasdk

`lib/armeabi-v7a/libcrypto.a`, `libssl.a` and `include/openssl` are OpenSSL
1.1.1w, the last 1.1.1 release, built from the official tarball (SHA-256
pinned in `build.sh`) by `.github/workflows/openssl.yml` with `build.sh`.

- **Assembly on.** The libraries before were 1.1.1n built with `no-asm`: AES,
  GHASH, SHA and RSA's Montgomery multiplication in plain C for every byte of
  the TLS session. Now OpenSSL's ARM assembly is in, and its NEON versions
  (bit-sliced AES for GCM's counter mode, NEON GHASH, NEON SHA and Montgomery)
  are chosen at run time on CPUs with NEON, as the Tegra 3 has. On Android 4.0
  there is no `getauxval`, so OpenSSL finds NEON with its SIGILL probe.
- **Same features.** No EC, no DH (RSA key exchange), TLS 1.1 and 1.2, no
  engines, no sockets: `build.sh` stops if `opensslconf.h` disables anything
  other than before, assembly apart.
- **Checked.** `tools/native/openssl_check.sh` runs a test binary under qemu as
  a Cortex-A9 (NEON, no ARMv8 crypto, the Tegra 3's core): AES-128-GCM over a
  16 KB record, SHA-256, SHA-1 and an RSA-2048 signature against Python's
  `cryptography`, and five TLS 1.2 sessions with 64 KB each way. The first run
  found `armcap 0x1` (NEON) and passed.
- **Linked privately.** aasdk links them with `--exclude-libs`, so OpenSSL's
  symbols are not exported and the assembly's PC-relative reference to
  `OPENSSL_armcap_P` is resolved at link time.

The x86 libraries are the old ones: the app is built for armeabi-v7a only.
