#!/usr/bin/env python3
"""Fetch an explicitly supplied archived APK after validating its SHA-256."""
import hashlib, os, re, sys, urllib.parse, urllib.request
from pathlib import Path

def main():
    url = os.environ.get('FIXTURE_URL', '')
    digest = os.environ.get('FIXTURE_SHA256', '').lower()
    if urllib.parse.urlsplit(url).scheme != 'https' or not re.fullmatch(r'[0-9a-f]{64}', digest):
        raise SystemExit('Archived release assets were removed. Supply an HTTPS archived-APK URL and its exact SHA-256; no current APK is substituted.')
    target = Path(sys.argv[1]); temporary = target.with_suffix('.download')
    target.parent.mkdir(parents=True, exist_ok=True)
    try:
        with urllib.request.urlopen(url, timeout=60) as response:
            if urllib.parse.urlsplit(response.url).scheme != 'https':
                raise SystemExit('Fixture redirect must remain HTTPS')
            data = response.read(100 * 1024 * 1024 + 1)
        if len(data) > 100 * 1024 * 1024 or hashlib.sha256(data).hexdigest() != digest:
            raise SystemExit('Archived APK SHA-256 mismatch or size limit exceeded')
        temporary.write_bytes(data); temporary.replace(target)
    finally:
        temporary.unlink(missing_ok=True)

if __name__ == '__main__':
    main()
