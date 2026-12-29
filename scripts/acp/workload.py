"""Local ACP soak. Requires a trusted bridge with the built-in inert peers."""
import argparse
import json
import math
from pathlib import Path
import statistics
import subprocess
import time

import smoke


def sample(pid):
    # POSIX ps reports KiB. Do not request arguments, names or environment.
    raw = subprocess.check_output(["ps", "-axo", "pid=,ppid=,rss="], text=True, timeout=5)
    usage = {}
    children = []
    for line in raw.splitlines():
        child, parent, rss = map(int, line.split())
        if child == pid:
            usage["bridgeKiB"] = rss
        if parent == pid:
            children.append(rss)
    if "bridgeKiB" not in usage:
        raise RuntimeError("bridge exited")
    return dict(usage, children=len(children), childKiB=sum(children))


def run(binary, cycles, seconds):
    start = time.monotonic()
    with smoke.isolated(binary) as host:
        initial = sample(host.pid)
        if initial["children"]:
            raise RuntimeError("unexpected child before review")
        yield dict(phase="idle", size=Path(binary).stat().st_size, **initial)
        for index in range(cycles):
            due = start + seconds * index / cycles
            if due > time.monotonic():
                time.sleep(due - time.monotonic())
            dialect = index % 2 + 1
            marks = []
            begin = time.monotonic()

            def observe(phase):
                elapsed = int(1000 * (time.monotonic() - begin))
                info = sample(host.pid)
                if info["children"] != 1:
                    raise RuntimeError("unexpected worker count at " + phase)
                marks.append(dict(phase=phase, wallMs=elapsed, **info))

            smoke.check(host, dialect, observe)
            after = sample(host.pid)
            if after["children"]:
                raise RuntimeError("worker not reaped")
            yield dict(phase="cycle", index=index, dialect=dialect, marks=marks, **after)
        remaining = start + seconds - time.monotonic()
        if remaining > 0:
            time.sleep(remaining)
        yield dict(phase="finished", elapsedMs=int((time.monotonic()-start)*1000), **sample(host.pid))


def summary(rows):
    if len(rows) < 4 or rows[0]["phase"] != "idle" or rows[-1]["phase"] != "finished" or (
            rows[0]["children"] or rows[-1]["children"]):
        raise ValueError("incomplete workload")
    result = {"elapsedMs": rows[-1]["elapsedMs"], "initialKiB": rows[0]["bridgeKiB"],
              "finalKiB": rows[-1]["bridgeKiB"], "size": rows[0]["size"]}
    for i, row in enumerate(rows[1:-1]):
        times = [m["wallMs"] for m in row["marks"]]
        if row["phase"] != "cycle" or row["index"] != i or row["dialect"] != 1+i%2 or row["children"] or (
                times != sorted(times)) or any(
                m["children"] != 1 or m["wallMs"] < 0 for m in row["marks"]) or [m["phase"] for m in row["marks"]] != [
                "ready", "reattached", "allow_once", "reject_once", "cancel"]:
            raise ValueError("invalid cycle")
    for v in (1, 2):
        items = [r["marks"] for r in rows[1:-1] if r["dialect"] == v]
        ready = sorted(item[0]["wallMs"] for item in items)
        end = sorted(item[-1]["wallMs"] for item in items)
        result["v"+str(v)] = dict(
            n=len(ready), readyP50Ms=statistics.median(ready), readyP95Ms=ready[math.ceil(.95*len(ready))-1],
            cancelObservedP50Ms=statistics.median(end), cancelObservedP95Ms=end[math.ceil(.95*len(end))-1],
            bridgeMaxKiB=max(m["bridgeKiB"] for item in items for m in item),
            childMaxKiB=max(m["childKiB"] for item in items for m in item))
    return result


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    target = cli.add_mutually_exclusive_group(required=True)
    target.add_argument("--bridge", type=Path)
    target.add_argument("--summary", type=Path)
    cli.add_argument("--cycles", type=int, default=10)
    cli.add_argument("--seconds", type=int, default=0)
    args = cli.parse_args()
    if args.summary:
        print(json.dumps(summary([json.loads(line) for line in args.summary.read_text().splitlines()])))
    else:
        if not 2 <= args.cycles <= 200 or not 0 <= args.seconds <= 3600:
            cli.error("expect 2–200 cycles over 0–3600 seconds")
        for record in run(args.bridge, args.cycles, args.seconds):
            print(json.dumps(record), flush=True)
