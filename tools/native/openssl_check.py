#!/usr/bin/env python3
"""Checks the armeabi-v7a OpenSSL that aasdk links against answers computed here.

Runs openssl_check (tools/native/openssl_check.c, built for ARM) under qemu
with -cpu cortex-a9, the Tegra 3's core: NEON, no ARMv8 crypto. The same
code paths as in the car. The key, certificate and ECDH scalars are made
here, fresh each run, so no key lives in the repository; the expected
values come from Python's cryptography package (a different
implementation, on x86).

Usage: openssl_check.py BINARY [RUNNER...]
  e.g. openssl_check.py ./openssl_check qemu-arm-static -cpu cortex-a9
"""
import datetime
import hashlib
import os
import subprocess
import sys
import tempfile

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding, rsa
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.x509.oid import NameOID

P256_ORDER = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551
ARMV7_NEON, ARMV8_AES, ARMV8_PMULL = 1 << 0, 1 << 2, 1 << 5
# RSA key exchange, as aasdk's OpenSSL offers (built without EC and DH).
CIPHERS = ["default", "AES128-GCM-SHA256", "AES256-GCM-SHA384", "AES128-SHA", "AES128-SHA256"]


def pattern(size, mul, add):
    return bytes(((i * mul + add) & 0xFF) for i in range(size))


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    binary, runner = sys.argv[1], sys.argv[2:]
    work = tempfile.mkdtemp()

    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "jazzplay-openssl-check")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=1))
            .sign(key, hashes.SHA256()))
    key_path = os.path.join(work, "key.pem")
    cert_path = os.path.join(work, "cert.pem")
    with open(key_path, "wb") as f:
        f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.TraditionalOpenSSL,
                                  serialization.NoEncryption()))
    with open(cert_path, "wb") as f:
        f.write(cert.public_bytes(serialization.Encoding.PEM))

    d1 = int.from_bytes(os.urandom(32), "big") % (P256_ORDER - 1) + 1
    d2 = int.from_bytes(os.urandom(32), "big") % (P256_ORDER - 1) + 1
    shared = ec.derive_private_key(d1, ec.SECP256R1()).exchange(
        ec.ECDH(), ec.derive_private_key(d2, ec.SECP256R1()).public_key())

    gcm = AESGCM(bytes(range(16))).encrypt(bytes(range(16, 28)), pattern(16384 + 37, 131, 7),
                                           bytes(range(100, 113)))
    data = pattern(100000, 73, 5)
    signature = key.sign(b"JazzPlay RSA check", padding.PKCS1v15(), hashes.SHA256())
    expected = {
        "gcm": hashlib.sha256(gcm).hexdigest(),
        "sha256": hashlib.sha256(data).hexdigest(),
        "sha1": hashlib.sha1(data).hexdigest(),
        "ecdh": shared.hex(),
        "rsa": hashlib.sha256(signature).hexdigest(),
    }

    run = subprocess.run(runner + [binary, key_path, cert_path, format(d1, "x"), format(d2, "x")],
                         capture_output=True, text=True, timeout=1800)
    sys.stdout.write(run.stdout)
    sys.stderr.write(run.stderr)
    got = {}
    tls = []
    armcap = None
    for line in run.stdout.splitlines():
        parts = line.split()
        if len(parts) >= 3 and parts[0] == "tls" and parts[2] == "ok":
            tls.append(parts[1])
        elif len(parts) == 2 and parts[0] in expected:
            got[parts[0]] = parts[1]
            if parts[1] == "skipped":
                del expected[parts[0]]
        elif len(parts) == 2 and parts[0] == "armcap" and parts[1] != "none":
            armcap = int(parts[1], 16)

    problems = []
    if run.returncode != 0:
        problems.append("the check exited with %d" % run.returncode)
    for name, value in expected.items():
        if got.get(name) != value:
            problems.append("%s: got %s, expected %s" % (name, got.get(name), value))
    for cipher in CIPHERS:
        if cipher not in tls:
            problems.append("tls %s did not complete" % cipher)
    if runner and armcap is not None:
        # On a Cortex-A9: NEON found, no ARMv8 instructions taken.
        if not armcap & ARMV7_NEON:
            problems.append("NEON not detected (armcap 0x%x)" % armcap)
        if armcap & (ARMV8_AES | ARMV8_PMULL):
            problems.append("ARMv8 crypto reported on a Cortex-A9 (armcap 0x%x)" % armcap)
    if problems:
        print("OpenSSL check FAILED:\n  " + "\n  ".join(problems))
        return 1
    print("OpenSSL check passed: %d known answers, %d TLS sessions" % (len(expected), len(tls)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
