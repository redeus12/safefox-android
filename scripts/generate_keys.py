#!/usr/bin/env python3
"""
Generates an Ed25519 signing keypair for SafeFox automatic blocklist updates.

Usage:
  pip install cryptography
  python3 scripts/generate_keys.py

Outputs:
  - SAFEFOX_BLOCKLIST_PRIVKEY_PEM (store in GitHub Actions Secret!)
  - SAFEFOX_BLOCKLIST_PUBKEY_B64  (store in GitHub Actions Variable / BlocklistVerifier.kt)
"""

import base64
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey


def main() -> None:
    priv = Ed25519PrivateKey.generate()
    pub = priv.public_key()

    priv_pem = priv.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.PKCS8,
        encryption_algorithm=serialization.NoEncryption(),
    ).decode("utf-8")

    pub_der = pub.public_bytes(
        encoding=serialization.Encoding.DER,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    )
    pub_b64 = base64.b64encode(pub_der).decode("ascii")

    print("=== STORE AS GITHUB SECRET: SAFEFOX_BLOCKLIST_PRIVKEY_PEM ===")
    print(priv_pem.strip())
    print()
    print("=== STORE AS GITHUB VARIABLE: SAFEFOX_BLOCKLIST_PUBKEY_B64 ===")
    print(pub_b64)


if __name__ == "__main__":
    main()
