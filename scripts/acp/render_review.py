"""Render local evidence without requesting scripts, fonts, accounts or network access."""
import argparse
import csv
import json
from pathlib import Path

import ledger
import workload

DOCS = ledger.ROOT.parents[1] / "docs/acp_docs"


def tsv(root, name):
    with (root / "qualification" / (name + ".tsv")).open(encoding="utf-8") as file:
        return list(csv.DictReader(file, delimiter="\t"))


def item(name, middle, end, filters, *details):
    return dict(name=name, middle=middle, end=end, filters=filters, details="\n".join(details))


def collect(docs=DOCS):
    release = json.loads((docs / "release/inputs.json").read_text(), object_pairs_hook=ledger.unique_object)
    contents = dict(app=release["app"], code=release["code"], methods=[], sources=[], targets=[], runs=[])
    for row in tsv(docs, "methods"):
        dialect = "v1" if row["schema"].startswith("schema-v1.") else "v2 Preview"
        contents["methods"].append(item(
            row["method"] + " · " + dialect, row["recipient"], row["direction_and_generation"], [dialect],
            row["schema"], "Gate · " + row["guard"], "Handler · " + row["component"],
            "Related test · " + row["related_test"] + " · " + row["related_result"],
            "Conformance · " + row["conformance"]))
    for row in tsv(docs, "sources"):
        directory = row["source"] == "directory"
        name = row["directory_name"] if directory else row["id"]
        filters = ["Directory" if directory else "Registry"]
        if row["change"] == "changed":
            filters.append("Changed releases")
        if row["missing_digest"]:
            filters.append("Missing digests")
        details = ["Source ID · " + row["id"], "Runtime · " + row["runtime"]]
        for field, label in (("pinned_version", "Pinned"), ("candidate_version", "Candidate"),
                             ("routes", "Routes"), ("binary_targets", "Targets"), ("missing_digest", "No digest")):
            if row[field]:
                details.append(label + " · " + row[field].replace(",", ", "))
        contents["sources"].append(item(name, row["source"], row["change"] or "—", filters, *details))
    for target, line in sorted(release["targets"].items()):
        if set(line["decision"].values()) != {"withhold"} or line["reviewer"] or line["signature"]:
            raise ValueError("This review displays unsigned holds only")
        contents["targets"].append(item(target, "Pending", "Withhold", [target.split("-")[0]],
                                        "Required · " + line["pending"],
                                        "On hold · " + ", ".join(line["decision"])))
    for label, path in (("Before sharing fix", "qualification/soak-before.jsonl"),
                        ("After sharing fix", "qualification/soak-after.jsonl"),
                        ("Rollout controls", "release/soak-controls.jsonl"),
                        ("Frozen bridge", "release/soak-final.jsonl")):
        file = docs / path
        if not file.is_file():
            continue
        data = workload.summary([json.loads(line) for line in file.read_text().splitlines()])
        for v, dialect in (("v1", "v1"), ("v2", "v2 Preview")):
            run = data[v]
            if run["n"] != 50 or data["elapsedMs"] < 1800000:
                raise ValueError("Incomplete trial")
            contents["runs"].append(item(label + " · " + dialect, f"{run['readyP50Ms']:g} ms",
                                          f"{run['readyP95Ms']:g} ms", [dialect],
                                          f"Peak bridge · {run['bridgeMaxKiB']:,} KiB",
                                          f"Peak worker · {run['childMaxKiB']:,} KiB",
                                          f"Bridge after 100 sessions · {data['finalKiB']:,} KiB",
                                          "Workers after stop · 0"))
    return contents


def render(data):
    template = (ledger.ROOT / "review.html.in").read_text()
    if template.count("__REVIEW_DATA__") != 1:
        raise ValueError("missing data slot")
    # None of the values is markup. Escape closing script tags in the
    # envelope and let the renderer assign only textContent.
    payload = json.dumps(data, ensure_ascii=True, separators=(",", ":")).replace("<", "\\u003c")
    return template.replace("__REVIEW_DATA__", payload)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    with args.output.open("x", encoding="utf-8") as output:
        output.write(render(collect()))
