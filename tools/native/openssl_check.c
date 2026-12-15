/*
 * Checks the armeabi-v7a OpenSSL that aasdk links, built with its ARM
 * assembly: run under qemu with -cpu cortex-a9 (NEON, no ARMv8 crypto), it
 * takes the same code paths as on the Tegra 3. It prints one line per check;
 * openssl_check.py compares them with answers computed on the host by
 * another implementation, and the TLS lines check a whole handshake and
 * 64 KB each way, as Android Auto uses them (TLS 1.2, aasdk's client method,
 * RSA key exchange: aasdk's build has no EC and no DH).
 *
 * Usage: openssl_check key.pem cert.pem ecdh-scalar-1-hex ecdh-scalar-2-hex
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <openssl/bn.h>
#include <openssl/crypto.h>
#include <openssl/ec.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/obj_mac.h>
#include <openssl/pem.h>
#include <openssl/rsa.h>
#include <openssl/sha.h>
#include <openssl/ssl.h>

#if defined(__arm__)
/* Set by OpenSSL's start-up probe: which assembly paths it chose. */
extern unsigned int OPENSSL_armcap_P;
#endif

#if defined(__ANDROID__)
/* A static test binary has no dynamic loader; OpenSSL's DSO code needs the names only. */
__attribute__((weak)) void *dlopen(const char *file, int mode) { (void)file; (void)mode; return NULL; }
__attribute__((weak)) int dlclose(void *handle) { (void)handle; return 0; }
__attribute__((weak)) void *dlsym(void *handle, const char *name) { (void)handle; (void)name; return NULL; }
__attribute__((weak)) char *dlerror(void) { return (char *)"no dynamic loading"; }
__attribute__((weak)) int dladdr(const void *addr, void *info) { (void)addr; (void)info; return 0; }
#endif

static int failures = 0;

static void fail(const char *what) {
    fprintf(stderr, "FAIL %s\n", what);
    ERR_print_errors_fp(stderr);
    ++failures;
}

static void print_hex(const char *name, const unsigned char *data, size_t size) {
    printf("%s ", name);
    for (size_t i = 0; i < size; ++i) {
        printf("%02x", data[i]);
    }
    printf("\n");
}

static unsigned char *pattern(size_t size, unsigned mul, unsigned add) {
    unsigned char *data = malloc(size);
    for (size_t i = 0; i < size; ++i) {
        data[i] = (unsigned char)((i * mul + add) & 0xff);
    }
    return data;
}

static void sha256_of(const unsigned char *data, size_t size, unsigned char out[32]) {
    SHA256(data, size, out);
}

/* AES-128-GCM over a TLS-sized message: bit-sliced AES (NEON) for CTR and NEON GHASH. */
static void check_gcm(void) {
    unsigned char key[16], iv[12], aad[13], tag[16], digest[32];
    for (int i = 0; i < 16; ++i) key[i] = (unsigned char)i;
    for (int i = 0; i < 12; ++i) iv[i] = (unsigned char)(16 + i);
    for (int i = 0; i < 13; ++i) aad[i] = (unsigned char)(100 + i);
    const size_t size = 16384 + 37;
    unsigned char *plain = pattern(size, 131, 7);
    unsigned char *sealed = malloc(size + 16);
    unsigned char *opened = malloc(size);
    int len = 0, total = 0;

    EVP_CIPHER_CTX *ctx = EVP_CIPHER_CTX_new();
    if (!EVP_EncryptInit_ex(ctx, EVP_aes_128_gcm(), NULL, NULL, NULL)
        || !EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN, 12, NULL)
        || !EVP_EncryptInit_ex(ctx, NULL, NULL, key, iv)
        || !EVP_EncryptUpdate(ctx, NULL, &len, aad, sizeof(aad))
        || !EVP_EncryptUpdate(ctx, sealed, &len, plain, (int)size)) {
        fail("gcm encrypt");
        goto done;
    }
    total = len;
    if (!EVP_EncryptFinal_ex(ctx, sealed + total, &len)
        || !EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_GET_TAG, 16, tag)) {
        fail("gcm encrypt final");
        goto done;
    }
    total += len;
    memcpy(sealed + total, tag, 16);
    sha256_of(sealed, (size_t)total + 16, digest);
    print_hex("gcm", digest, sizeof(digest));

    EVP_CIPHER_CTX_reset(ctx);
    if (!EVP_DecryptInit_ex(ctx, EVP_aes_128_gcm(), NULL, NULL, NULL)
        || !EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN, 12, NULL)
        || !EVP_DecryptInit_ex(ctx, NULL, NULL, key, iv)
        || !EVP_DecryptUpdate(ctx, NULL, &len, aad, sizeof(aad))
        || !EVP_DecryptUpdate(ctx, opened, &len, sealed, total)
        || !EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_TAG, 16, tag)
        || EVP_DecryptFinal_ex(ctx, opened + len, &len) <= 0
        || memcmp(opened, plain, size) != 0) {
        fail("gcm decrypt");
    }
done:
    EVP_CIPHER_CTX_free(ctx);
    free(plain);
    free(sealed);
    free(opened);
}

static void check_digests(void) {
    const size_t size = 100000;
    unsigned char *data = pattern(size, 73, 5);
    unsigned char digest[32], digest1[20];
    SHA256(data, size, digest);
    print_hex("sha256", digest, sizeof(digest));
    SHA1(data, size, digest1);
    print_hex("sha1", digest1, sizeof(digest1));
    free(data);
}

/* ECDH on P-256: d1 * (d2 * G), x coordinate (only where the build has EC). */
static void check_ecdh(const char *d1hex, const char *d2hex) {
#if defined(OPENSSL_NO_EC)
    (void)d1hex;
    (void)d2hex;
    printf("ecdh skipped\n");
#else
    BN_CTX *bn = BN_CTX_new();
    EC_GROUP *group = EC_GROUP_new_by_curve_name(NID_X9_62_prime256v1);
    BIGNUM *d1 = NULL, *d2 = NULL, *x = BN_new(), *x2 = BN_new();
    EC_POINT *q2 = EC_POINT_new(group), *q1 = EC_POINT_new(group);
    EC_POINT *s12 = EC_POINT_new(group), *s21 = EC_POINT_new(group);
    unsigned char out[32];
    if (!BN_hex2bn(&d1, d1hex) || !BN_hex2bn(&d2, d2hex)
        || !EC_POINT_mul(group, q2, d2, NULL, NULL, bn) || !EC_POINT_mul(group, q1, d1, NULL, NULL, bn)
        || !EC_POINT_mul(group, s12, NULL, q2, d1, bn) || !EC_POINT_mul(group, s21, NULL, q1, d2, bn)
        || !EC_POINT_get_affine_coordinates_GFp(group, s12, x, NULL, bn)
        || !EC_POINT_get_affine_coordinates_GFp(group, s21, x2, NULL, bn)
        || BN_cmp(x, x2) != 0 || BN_bn2binpad(x, out, sizeof(out)) != sizeof(out)) {
        fail("ecdh");
    } else {
        print_hex("ecdh", out, sizeof(out));
    }
    EC_POINT_free(q1);
    EC_POINT_free(q2);
    EC_POINT_free(s12);
    EC_POINT_free(s21);
    BN_free(d1);
    BN_free(d2);
    BN_free(x);
    BN_free(x2);
    EC_GROUP_free(group);
    BN_CTX_free(bn);
#endif
}

/* RSA-2048 PKCS#1 v1.5 signature with SHA-256 (Montgomery multiplication in NEON). */
static void check_rsa(const char *keyfile) {
    FILE *file = fopen(keyfile, "r");
    EVP_PKEY *pkey = file ? PEM_read_PrivateKey(file, NULL, NULL, NULL) : NULL;
    if (file) fclose(file);
    RSA *rsa = pkey ? EVP_PKEY_get1_RSA(pkey) : NULL;
    if (rsa == NULL) {
        fail("rsa key");
        EVP_PKEY_free(pkey);
        return;
    }
    static const char message[] = "JazzPlay RSA check";
    unsigned char digest[32], sigdigest[32];
    SHA256((const unsigned char *)message, strlen(message), digest);
    unsigned char *sig = malloc((size_t)RSA_size(rsa));
    unsigned int siglen = 0;
    if (!RSA_sign(NID_sha256, digest, sizeof(digest), sig, &siglen, rsa)
        || !RSA_verify(NID_sha256, digest, sizeof(digest), sig, siglen, rsa)) {
        fail("rsa sign");
    } else {
        SHA256(sig, siglen, sigdigest);
        print_hex("rsa", sigdigest, sizeof(sigdigest));
    }
    free(sig);
    RSA_free(rsa);
    EVP_PKEY_free(pkey);
}

/* Moves what one side wrote to the other side's input. */
static void pump(BIO *from, BIO *to) {
    unsigned char buf[4096];
    int n;
    while ((n = BIO_read(from, buf, sizeof(buf))) > 0) {
        BIO_write(to, buf, n);
    }
}

static int transfer(SSL *writer, BIO *writer_out, SSL *reader, BIO *reader_in, size_t size, unsigned mul) {
    unsigned char *data = pattern(size, mul, 3);
    unsigned char *got = malloc(size);
    size_t sent = 0, received = 0;
    int ok = 1;
    while (received < size && ok) {
        if (sent < size) {
            const int chunk = (int)(size - sent > 16384 ? 16384 : size - sent);
            const int n = SSL_write(writer, data + sent, chunk);
            if (n <= 0) ok = 0; else sent += (size_t)n;
        }
        pump(writer_out, reader_in);
        int n;
        while ((n = SSL_read(reader, got + received, (int)(size - received))) > 0) {
            received += (size_t)n;
        }
        if (n <= 0 && SSL_get_error(reader, n) != SSL_ERROR_WANT_READ) ok = 0;
    }
    ok = ok && memcmp(data, got, size) == 0;
    free(data);
    free(got);
    return ok;
}

static void check_tls(const char *keyfile, const char *certfile, const char *cipher) {
    SSL_CTX *server_ctx = SSL_CTX_new(TLS_server_method());
    SSL_CTX *client_ctx = SSL_CTX_new(TLSv1_2_client_method()); /* as aasdk's SSLWrapper */
    SSL_CTX_set_max_proto_version(server_ctx, TLS1_2_VERSION);
    if (SSL_CTX_use_certificate_file(server_ctx, certfile, SSL_FILETYPE_PEM) != 1
        || SSL_CTX_use_PrivateKey_file(server_ctx, keyfile, SSL_FILETYPE_PEM) != 1
        || (cipher && (SSL_CTX_set_cipher_list(server_ctx, cipher) != 1
                       || SSL_CTX_set_cipher_list(client_ctx, cipher) != 1))) {
        fail("tls setup");
        SSL_CTX_free(server_ctx);
        SSL_CTX_free(client_ctx);
        return;
    }
    SSL *client = SSL_new(client_ctx), *server = SSL_new(server_ctx);
    BIO *client_in = BIO_new(BIO_s_mem()), *client_out = BIO_new(BIO_s_mem());
    BIO *server_in = BIO_new(BIO_s_mem()), *server_out = BIO_new(BIO_s_mem());
    SSL_set_bio(client, client_in, client_out);
    SSL_set_bio(server, server_in, server_out);
    SSL_set_connect_state(client);
    SSL_set_accept_state(server);
    int rounds = 0;
    while ((!SSL_is_init_finished(client) || !SSL_is_init_finished(server)) && rounds++ < 20) {
        SSL_do_handshake(client);
        pump(client_out, server_in);
        SSL_do_handshake(server);
        pump(server_out, client_in);
    }
    char label[96];
    snprintf(label, sizeof(label), "tls %s", cipher ? cipher : "default");
    if (!SSL_is_init_finished(client) || !SSL_is_init_finished(server)) {
        fail(label);
    } else if (!transfer(client, client_out, server, server_in, 65536, 29)
               || !transfer(server, server_out, client, client_in, 65536, 53)) {
        fail(label);
    } else {
        printf("%s ok %s %s\n", label, SSL_get_version(client), SSL_get_cipher_name(client));
    }
    SSL_free(client);
    SSL_free(server);
    SSL_CTX_free(server_ctx);
    SSL_CTX_free(client_ctx);
}

int main(int argc, char **argv) {
    if (argc != 5) {
        fprintf(stderr, "usage: %s key.pem cert.pem d1hex d2hex\n", argv[0]);
        return 2;
    }
    OPENSSL_init_ssl(0, NULL);
    printf("version %s\n", OpenSSL_version(OPENSSL_VERSION));
#if defined(__arm__)
    printf("armcap 0x%x\n", OPENSSL_armcap_P);
#else
    printf("armcap none\n");
#endif
    check_gcm();
    check_digests();
    check_ecdh(argv[3], argv[4]);
    check_rsa(argv[1]);
    check_tls(argv[1], argv[2], NULL);
    check_tls(argv[1], argv[2], "AES128-GCM-SHA256");
    check_tls(argv[1], argv[2], "AES256-GCM-SHA384");
    check_tls(argv[1], argv[2], "AES128-SHA");
    check_tls(argv[1], argv[2], "AES128-SHA256");
    printf("failures %d\n", failures);
    return failures == 0 ? 0 : 1;
}
