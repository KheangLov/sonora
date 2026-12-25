#!/usr/bin/env python3
"""
Builds Sonora's release signing key from one secret passphrase, so the key can be set up from a
phone (one GitHub secret, no keytool) and recreated any time from the same passphrase.

The same passphrase always gives the same RSA key and the same certificate, byte for byte, which
is what Android checks before it installs an update over the app you have.

Usage: SIGNING_PASSPHRASE=... derive_signing_key.py OUT.p12
Prints the certificate's SHA-256. The .p12 is protected with the passphrase itself.
"""
import datetime
import hashlib
import hmac
import os
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID

SALT = b"sonora-apk-signing-v1"
ITERATIONS = 600_000
BITS = 3072  # RSA modulus size


class Drbg:
    """HMAC-SHA256 in counter mode: a deterministic stream of bytes from the seed."""

    def __init__(self, seed: bytes):
        self.seed = seed
        self.counter = 0

    def bytes(self, n: int) -> bytes:
        out = b""
        while len(out) < n:
            self.counter += 1
            out += hmac.new(self.seed, self.counter.to_bytes(8, "big"), hashlib.sha256).digest()
        return out[:n]

    def int(self, bits: int) -> int:
        return int.from_bytes(self.bytes((bits + 7) // 8), "big") >> ((8 - bits % 8) % 8)


SMALL_PRIMES = [p for p in range(3, 2000) if all(p % d for d in range(2, int(p ** 0.5) + 1))]


def is_probable_prime(n: int, rng: Drbg, rounds: int = 64) -> bool:
    if n < 2:
        return False
    for p in SMALL_PRIMES:
        if n % p == 0:
            return n == p
    d, s = n - 1, 0
    while d % 2 == 0:
        d //= 2
        s += 1
    for _ in range(rounds):
        a = 2 + rng.int(n.bit_length()) % (n - 3)
        x = pow(a, d, n)
        if x in (1, n - 1):
            continue
        for _ in range(s - 1):
            x = pow(x, 2, n)
            if x == n - 1:
                break
        else:
            return False
    return True


def prime(bits: int, rng: Drbg, e: int) -> int:
    while True:
        c = rng.int(bits) | (3 << (bits - 2)) | 1  # top two bits set, odd
        if (c - 1) % e != 0 and is_probable_prime(c, rng):
            return c


def derive_key(passphrase: str) -> rsa.RSAPrivateKey:
    seed = hashlib.pbkdf2_hmac("sha256", passphrase.encode("utf-8"), SALT, ITERATIONS, 32)
    rng = Drbg(seed)
    e = 65537
    half = BITS // 2
    while True:
        p = prime(half, rng, e)
        q = prime(half, rng, e)
        if abs(p - q).bit_length() > half - 100:
            break
    if p < q:
        p, q = q, p
    lam = (p - 1) * (q - 1) // _gcd(p - 1, q - 1)
    d = pow(e, -1, lam)
    numbers = rsa.RSAPrivateNumbers(
        p=p, q=q, d=d,
        dmp1=d % (p - 1), dmq1=d % (q - 1), iqmp=pow(q, -1, p),
        public_numbers=rsa.RSAPublicNumbers(e, p * q),
    )
    return numbers.private_key()


def _gcd(a: int, b: int) -> int:
    while b:
        a, b = b, a % b
    return a


def certificate(key: rsa.RSAPrivateKey) -> x509.Certificate:
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Sonora")])
    # Fixed fields + RSA PKCS#1 v1.5 (a deterministic signature) => identical certificate every run.
    return (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(1)
        .not_valid_before(datetime.datetime(2026, 1, 1, tzinfo=datetime.timezone.utc))
        .not_valid_after(datetime.datetime(2126, 1, 1, tzinfo=datetime.timezone.utc))
        .sign(key, hashes.SHA256())  # RSA defaults to PKCS#1 v1.5
    )


def main() -> None:
    passphrase = os.environ.get("SIGNING_PASSPHRASE", "")
    if len(passphrase) < 16:
        sys.exit("SIGNING_PASSPHRASE must be at least 16 characters")
    key = derive_key(passphrase)
    cert = certificate(key)
    blob = pkcs12.serialize_key_and_certificates(
        b"sonora", key, cert, None,
        serialization.BestAvailableEncryption(passphrase.encode("utf-8")),
    )
    with open(sys.argv[1], "wb") as f:
        f.write(blob)
    print(hashlib.sha256(cert.public_bytes(serialization.Encoding.DER)).hexdigest())


if __name__ == "__main__":
    main()
