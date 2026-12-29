"""Write compact, public, tab-separated evidence from reviewed local inputs."""
import argparse
import csv
from pathlib import Path

import ledger
import qualification as q


def table(path, header, rows):
    with path.open("x", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
        writer.writerow(header.split())
        for row in rows:
            # Do not let untrusted catalog cells become spreadsheet formulas.
            writer.writerow([("'" + str(s) if str(s).lstrip().startswith(("=", "-", "+", "@")) else s)
                             for s in row])


def record(dest, protocol_root, candidate, runs):
    rows = list(q.protocol(protocol_root, q.go_evidence(runs)))
    agents = list(q.inventory(candidate))
    dest.mkdir(parents=True, exist_ok=True)
    methods = [r for r in rows if r["directionCheck"]]
    if len(methods) != 51:
        raise ValueError("unreviewed method count")
    table(dest / "methods.tsv", "schema recipient method guard component direction_and_generation related_test related_result conformance",
          ((r["tag"], r["recipient"], r["methods"][0], r["gates"][0], r["handlers"][0],
            ",".join(r["directionCheck"]["outcomes"]) or "not run",
            next(iter(r["relatedChecks"])), ",".join(next(iter(r["relatedChecks"].values()))) or "not run",
            r["status"]) for r in methods))
    table(dest / "sources.tsv", "source id directory_name pinned_version candidate_version change routes binary_targets missing_digest runtime",
          ((a["source"], a["id"], a.get("name"), a.get("release"), a.get("candidate"), a.get("change"),
            ",".join(a.get("distributions", [])), ",".join(a.get("targets", [])), ",".join(a.get("missingDigest", [])),
            a["runtime"]) for a in agents))
    return q.summarize(rows, agents)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--protocol", type=Path, required=True)
    cli.add_argument("--candidate", type=Path, required=True)
    cli.add_argument("--go", type=Path, action="append", required=True)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    print(ledger.canonical(record(args.output, args.protocol, args.candidate, args.go)))
