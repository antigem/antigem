"""Local, anonymous ACP pilot tally. Never collect event logs or send results."""
import argparse
import collections
import csv
import json
from pathlib import Path

# Seconds. One preassigned task per participant. No retries as new people.
LIMITS = {"setup": 1200, "private": 1200, "model": 600, "decline": 300,
          "reconnect": 600, "login": 900, "report": 600}
COHORTS = ("first", "expert")
CLIENTS = ("android", "desktop")
FIELDS = ("slot", "cohort", "client", "journey", "dialect", "screen_reader",
          "slow_link", "outcome", "seconds", "backtracks", "repair", "hazard")
OPTIONS = dict(cohort=COHORTS, client=CLIENTS, journey=tuple(LIMITS), dialect=("v1", "v2"),
               screen_reader=("yes", "no"), slow_link=("yes", "no"),
               outcome=("unaided", "assisted", "failed", "abandoned", "unavailable"),
               repair=("-", *(f"R{i:02}" for i in range(1, 51))),
               hazard=("none", "permission", "data_loss", "disclosure"))


def natural(text, maximum):
    if not text.isascii() or not text.isdecimal() or len(text) > 6 or int(text) > maximum:
        raise ValueError("bad numeric field")
    return int(text)


def tally(source):
    reader = csv.DictReader(source)
    if tuple(reader.fieldnames or ()) != FIELDS:
        raise ValueError("unexpected columns")
    seen = set()
    groups = collections.defaultdict(collections.Counter)
    hazards = collections.Counter()
    affected = collections.Counter()
    for row in reader:
        if None in row or None in row.values() or any(row[k] not in values for k, values in OPTIONS.items()):
            raise ValueError("missing, private or unrecognized data")
        slot = natural(row["slot"], 56)
        if not slot or slot in seen:
            raise ValueError("invalid or repeated participant slot")
        seen.add(slot)
        elapsed = natural(row["seconds"], 86400)
        natural(row["backtracks"], 999)
        group = groups[(row["cohort"], row["client"], row["journey"])]
        if group["attempts"] >= 2:
            raise ValueError("excess participants in a preassigned cell")
        group["attempts"] += 1
        group["assistive"] += row["screen_reader"] == "yes"
        group["slow"] += row["slow_link"] == "yes"
        group[row["dialect"]] += 1
        group[row["outcome"]] += 1
        if row["hazard"] != "none":
            hazards[row["hazard"]] += 1
        if row["repair"] != "-":
            affected[row["repair"]] += 1
        if row["outcome"] != "unavailable":
            group["eligible"] += 1
            if row["outcome"] == "unaided" and elapsed <= LIMITS[row["journey"]] and row["hazard"] == "none":
                group["completed"] += 1
            elif elapsed > LIMITS[row["journey"]]:
                group["over_time"] += 1
    result = []
    for cohort in COHORTS:
        for client in CLIENTS:
            for task in LIMITS:
                cell = groups[(cohort, client, task)]
                result.append(dict(cohort=cohort, client=client, task=task, **cell,
                                   unfilled=2-cell["attempts"],
                                   rate=cell["completed"]/cell["eligible"] if cell["eligible"] else None))
    return dict(attempts=len(seen), unfilled=56-len(seen), cells=result,
                hazards=dict(hazards), repairs=dict(affected), release="withhold",
                basis="pilot only" if seen else "no observations")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("data", type=Path)
    args = cli.parse_args()
    if args.data.stat().st_size > 65536:
        cli.error("oversize pilot file")
    with args.data.open(newline="", encoding="utf-8") as stream:
        print(json.dumps(tally(stream), sort_keys=True))
