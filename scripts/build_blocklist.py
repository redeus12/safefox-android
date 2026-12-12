#!/usr/bin/env python3
"""
Downloads reputable open-source adult-domain blocklists (HaGeZi NSFW + OISD NSFW),
normalizes and deduplicates domains, writes a gzipped domain list + manifest.json,
and signs manifest.json with an Ed25519 private key.

Usage:
  python3 scripts/build_blocklist.py --output-dir dist/blocklist \
      --download-url "https://github.com/OWNER/REPO/releases/download/blocklist-latest/blocklist.gz"
"""

import argparse
import base64
import datetime
import gzip
import hashlib
import json
import os
import re
import sys
import urllib.request
from pathlib import Path

DEFAULT_SOURCES = [
    # HaGeZi NSFW domains list
    "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/domains/nsfw.txt",
    # OISD NSFW domains list
    "https://nsfw.oisd.nl/domainswild2",
    # StevenBlack Porn hosts (strong hentai & international coverage)
    "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts",
    # BlockListProject Porn list
    "https://blocklistproject.github.io/Lists/porn.txt",
]

CUSTOM_DOMAINS_FILE = Path(__file__).resolve().parent / "custom_domains.txt"

DOMAIN_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")


def normalize_line(raw: str) -> str | None:
    line = raw.strip().lower()
    if not line or line.startswith("#") or line.startswith("!") or line.startswith("["):
        return None
    # Strip inline comments
    if "#" in line:
        line = line.split("#", 1)[0].strip()
    # Handle hosts format (0.0.0.0 domain.com or 127.0.0.1 domain.com)
    parts = line.split()
    if len(parts) >= 2 and parts[0] in ("0.0.0.0", "127.0.0.1", "::", "::1"):
        line = parts[1]
    elif len(parts) > 1:
        return None
    # Strip adblock/wildcard prefixes
    if line.startswith("||"):
        line = line[2:]
    if line.endswith("^"):
        line = line[:-1]
    if line.startswith("*."):
        line = line[2:]
    line = line.strip(".")
    if not line or line in ("localhost", "localhost.localdomain"):
        return None
    try:
        ascii_domain = line.encode("idna").decode("ascii").lower().strip(".")
    except UnicodeError:
        return None
    if len(ascii_domain) > 253 or not DOMAIN_RE.match(ascii_domain):
        return None
    return ascii_domain


def fetch_source(url: str) -> list[str]:
    req = urllib.request.Request(url, headers={"User-Agent": "SafeFox-BlocklistBuilder/1.0"})
    with urllib.request.urlopen(req, timeout=60) as resp:
        data = resp.read().decode("utf-8", errors="ignore")
    return data.splitlines()


def sign_manifest(manifest_bytes: bytes, privkey_pem: str) -> str:
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

    key = serialization.load_pem_private_key(privkey_pem.encode("utf-8"), password=None)
    if not isinstance(key, Ed25519PrivateKey):
        raise ValueError("Provided private key is not Ed25519")
    sig = key.sign(manifest_bytes)
    return base64.b64encode(sig).decode("ascii")


def main() -> None:
    parser = argparse.ArgumentParser(description="Build and sign SafeFox adult-content blocklist")
    parser.add_argument("--output-dir", required=True, help="Output directory")
    parser.add_argument("--download-url", default="", help="HTTPS URL where blocklist.gz will be hosted")
    parser.add_argument("--baseline-mode", action="store_true", help="Write baseline.gz + baseline_manifest.json")
    parser.add_argument("--source", action="append", help="Override source URLs (repeatable)")
    args = parser.parse_args()

    sources = args.source if args.source else DEFAULT_SOURCES
    domains: set[str] = set()

    for url in sources:
        print(f"Fetching {url} ...", flush=True)
        try:
            lines = fetch_source(url)
            before = len(domains)
            for line in lines:
                norm = normalize_line(line)
                if norm:
                    domains.add(norm)
            print(f"  Added {len(domains) - before} unique domains (total: {len(domains)})")
        except Exception as exc:
            print(f"  WARNING: Failed to fetch {url}: {exc}", file=sys.stderr)

    # Always merge curated local Arabic + Hentai + Rule34 domains
    if CUSTOM_DOMAINS_FILE.exists():
        before = len(domains)
        for line in CUSTOM_DOMAINS_FILE.read_text(encoding="utf-8").splitlines():
            norm = normalize_line(line)
            if norm:
                domains.add(norm)
        print(f"  Merged {len(domains) - before} curated custom domains from {CUSTOM_DOMAINS_FILE.name} (total: {len(domains)})")

    if len(domains) < 1000:
        print(f"ERROR: Too few domains collected ({len(domains)}). Aborting.", file=sys.stderr)
        sys.exit(1)

    sorted_domains = sorted(domains)
    payload_text = ("\n".join(sorted_domains) + "\n").encode("utf-8")

    out_dir = Path(args.output_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    list_name = "baseline.dat" if args.baseline_mode else "blocklist.gz"
    manifest_name = "baseline_manifest.json" if args.baseline_mode else "manifest.json"

    gz_path = out_dir / list_name
    with gzip.GzipFile(filename="", mode="wb", fileobj=open(gz_path, "wb"), mtime=0) as gz:
        gz.write(payload_text)

    gz_bytes = gz_path.read_bytes()
    sha256_hex = hashlib.sha256(gz_bytes).hexdigest()

    now = datetime.datetime.now(datetime.timezone.utc)
    version = now.strftime("%Y.%m.%d.%H%M")
    manifest = {
        "version": version,
        "generated_at_epoch_ms": int(now.timestamp() * 1000),
        "domain_count": len(sorted_domains),
        "sha256": sha256_hex,
        "download_url": args.download_url,
    }
    manifest_bytes = (json.dumps(manifest, indent=2, sort_keys=True) + "\n").encode("utf-8")
    (out_dir / manifest_name).write_bytes(manifest_bytes)
    print(f"Wrote {gz_path} ({len(gz_bytes):,} bytes, {len(sorted_domains):,} domains)")
    print(f"Wrote {out_dir / manifest_name} (version={version}, sha256={sha256_hex[:16]}...)")

    privkey_pem = os.environ.get("SAFEFOX_BLOCKLIST_PRIVKEY_PEM", "").strip()
    if privkey_pem and not args.baseline_mode:
        sig_b64 = sign_manifest(manifest_bytes, privkey_pem)
        sig_path = out_dir / "manifest.sig"
        sig_path.write_text(sig_b64 + "\n", encoding="utf-8")
        print(f"Signed manifest -> {sig_path}")
    elif not args.baseline_mode:
        print("NOTE: SAFEFOX_BLOCKLIST_PRIVKEY_PEM not set; skipped manifest.sig generation.")


if __name__ == "__main__":
    main()
