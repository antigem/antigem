"""Record local Go notice filenames and digests, never fetch a dependency."""
import argparse
import csv
from pathlib import Path
import re

from release_review import ROOT, sha


def declarations(root):
    for use, directory in (("bridge", "agy_ide_bridge"), ("test-only", "scripts/acp/probe")):
        module = root / directory
        sums = {(name, version): digest for name, version, digest in
                (line.split() for line in (module / "go.sum").read_text().splitlines())}
        block = False
        for line in (module / "go.mod").read_text().splitlines():
            line = line.strip()
            if line == "require (":
                block = True
                continue
            if line == ")":
                block = False
                continue
            if not block and not line.startswith("require "):
                continue
            if not line or line.startswith("//"):
                continue
            name, version, *flags = line.removeprefix("require ").split()
            if not re.fullmatch(r"[a-z0-9.\-/]+", name) or ".." in name or name.startswith("/") or not re.fullmatch(
                    r"v[0-9A-Za-z.+-]+", version):
                raise ValueError("review module spelling")
            yield use, "indirect" if "indirect" in flags else "direct", name, version, sums[name, version]


def notices(root, cache):
    for use, role, module, version, checksum in declarations(root):
        path = cache / (module + "@" + version)
        if not path.is_dir() or not path.resolve().is_relative_to(cache.resolve()):
            raise ValueError("missing local module: " + module)
        files = [f for f in path.iterdir() if f.is_file() and
                 f.name.upper().startswith(("LICENSE", "NOTICE", "COPYING"))]
        files += [f for f in (path / "LICENSES").glob("**/*") if f.is_file()]
        if not files:
            raise ValueError("missing notice: " + module)
        for file in sorted(files):
            if not file.resolve().is_relative_to(path.resolve()):
                raise ValueError("notice escapes module")
            yield use, role, module, version, checksum, file.relative_to(path).as_posix(), sha(file)


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("cache", type=Path)
    args.add_argument("output", type=Path)
    options = args.parse_args()
    data = list(notices(ROOT, options.cache))
    with options.output.open("x", encoding="utf-8", newline="") as f:
        writer = csv.writer(f, delimiter="\t", lineterminator="\n")
        writer.writerow("use dependency module version go_sum notice sha256".split())
        writer.writerows(data)
    print(len(data), "local notice files inventoried")
