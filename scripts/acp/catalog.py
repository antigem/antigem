#!/usr/bin/env python3
"""Check the offline provenance and report exact coverage, without networking."""
from __future__ import annotations

import argparse
import collections
import hashlib
import json
from pathlib import Path
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[2]
BUNDLE = ROOT / "app/src/main/resources/ai/antigem/acp"
EXPECTED = "c90e924e265a25f65bfe0ca8585973fee223d91ffc8cea5598e6a6d00a3a7563"


def unique(pairs):
    data = {}
    for key, value in pairs:
        if key in data:
            raise ValueError("duplicate JSON key")
        data[key] = value
    return data


def rows(path):
    raw = path.read_bytes()
    if path.parent == BUNDLE:
        if hashlib.sha256(raw).hexdigest() != EXPECTED:
            raise ValueError("unexpected snapshot, review provenance before updating the pin")
    feed = json.loads(raw, object_pairs_hook=unique)
    seen = set()
    for a in feed["agents"]:
        identifier = a["id"]
        if identifier in seen:
            raise ValueError("duplicate ID")
        seen.add(identifier)
        routes = a["distribution"]
        binary = routes.get("binary", {})
        yield dict(source="registry", id=identifier, release=a["version"], format=feed["version"],
                   metadata=hashlib.sha256(json.dumps(a, sort_keys=True).encode()).hexdigest(),
                   distributions=sorted(routes), binary=sorted(binary),
                   missing=sorted(k for k, value in binary.items() if not value.get("sha256")),
                   runtime="untested")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--rows", action="store_true")
    cli.add_argument("--candidate", type=Path, help="local path to an untrusted candidate index")
    args = cli.parse_args()
    current = {row["id"]: row for row in rows(BUNDLE / "registry.json")}
    manual = {}
    for line in (BUNDLE / "directory.tsv").read_text(encoding="utf-8").splitlines():
        name, url = line.split("\t")
        link = urlparse(url)
        key = hashlib.sha256(url.encode()).hexdigest()[:24]
        if key in manual or link.scheme != "https" or not link.hostname or link.username:
            raise ValueError("bad setup reference")
        manual[key] = dict(source="directory", id=key, name=name, setup=url, runtime="untested")

    if args.candidate:
        other = {row["id"]: row for row in rows(args.candidate)}
        diff = dict(added=sorted(other.keys() - current.keys()), removed=sorted(current.keys() - other.keys()),
                    changed=sorted(key for key in current.keys() & other.keys() if current[key] != other[key]))
        print(json.dumps(diff))
        return int(any(diff.values()))
    if args.rows:
        for row in (*current.values(), *manual.values()):
            print(json.dumps(row, sort_keys=True))
        return 0
    count = collections.Counter(key for row in current.values() for key in row["distributions"])
    print(json.dumps(dict(registry=len(current), manual=len(manual), routes=count,
                          binary=sum(len(row["binary"]) for row in current.values()),
                          missing=sum(len(row["missing"]) for row in current.values())), sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
