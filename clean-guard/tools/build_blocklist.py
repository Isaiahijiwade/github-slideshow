#!/usr/bin/env python3
"""Rebuild app/src/main/assets/domains.bin from StevenBlack's adult-site list (MIT).

Each domain is stored as a 64-bit FNV-1a hash, sorted, big-endian. DomainSet.kt reads it.
Usage: python3 tools/build_blocklist.py [local-hosts-file]
"""
import pathlib, struct, sys, urllib.request

URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts"
OUT = pathlib.Path(__file__).parent.parent / "app/src/main/assets/domains.bin"
SKIP = {"0.0.0.0", "localhost", "localhost.localdomain", "local", "broadcasthost"}


def fnv1a(s: str) -> int:
    h = 0xCBF29CE484222325
    for b in s.encode("ascii"):
        h = ((h ^ b) * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def main():
    if len(sys.argv) > 1:
        text = pathlib.Path(sys.argv[1]).read_text()
    else:
        text = urllib.request.urlopen(URL).read().decode()
    domains = set()
    for line in text.splitlines():
        parts = line.split("#")[0].split()
        if len(parts) == 2 and parts[0] == "0.0.0.0":
            d = parts[1].lower().rstrip(".")
            if d not in SKIP and "." in d and d.isascii():
                domains.add(d[4:] if d.startswith("www.") else d)
    if len(domains) < 10_000:
        sys.exit(f"only {len(domains)} domains found; refusing to overwrite the list")
    signed = sorted(h - (1 << 64) if h >> 63 else h for h in {fnv1a(d) for d in domains})
    OUT.write_bytes(struct.pack(f">{len(signed)}q", *signed))
    print(f"{len(signed)} domains -> {OUT}")


main()
