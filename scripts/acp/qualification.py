"""Offline evidence join. Never run catalog programs or infer a whole-schema pass."""
import argparse
import collections
import json
import re
from urllib.parse import urlsplit
from pathlib import Path

import catalog
import compatibility
import ledger

BRIDGE = ledger.ROOT.parents[1] / "agy_ide_bridge/pkg/acp"
# A fixture is related evidence, not a claim that all descendants were asserted.
GROUPS = (
    ("initialize", "wire.go", "TestNegotiation", "requested dialect"),
    ("$/cancel_request", "dispatch.go", "TestCancellationAndLateAnswers", "same generation and ID"),
    ("authenticate auth/login", "account.go", "TestAccountsAndRevocation", "advertised auth method"),
    ("logout auth/logout", "account.go", "TestAccountsAndRevocation", "logout capability or v2 methods"),
    ("auth/status auth/status_update", "account.go", "TestAuthExpiryDoesNotResendInsertedWork", "auth.status"),
    ("session/new", "sessions.go", "TestSessionHistoryLifecycle", "approved roots and account"),
    ("session/load session/resume", "sessions.go", "TestReplayBoundaries", "scoped replay or resume"),
    ("session/list session/delete session/set_title session/close", "sessions.go", "TestSessionHistoryLifecycle", "peer method and session owner"),
    ("session/set_mode session/set_config_option", "controls.go", "TestSessionControlsAndDependentOptions", "current advertised choice"),
    ("session/options", "controls.go", "TestControlRefreshAndExplicitAcceptance", "provisional options only"),
    ("session/prompt", "session.go", "TestPreviewAndV1RemainIndependent", "exclusive turn and receipt"),
    ("session/update", "dispatch.go", "TestBoundedMixedHistory", "announced session and dialect"),
    ("session/cancel", "session.go", "TestTurnAndApproval", "matching submission"),
    ("session/request_permission", "decision.go", "TestDecisionRaceAndCancellation", "live ticket and option"),
    ("elicitation/create", "forms.go", "TestFormTypeAndPrivacy", "form or URL review"),
    ("elicitation/complete", "dispatch.go", "TestSimultaneousChildFormAndURL", "known URL flow"),
    ("fs/read_text_file", "textfile.go", "TestReadTextRangesAndEditor", "root and read grant"),
    ("fs/write_text_file", "textfile.go", "TestAtomicTextAndRecovery", "revision and write grant"),
    ("terminal/create", "terminal.go", "TestTerminalPlanScope", "approved argv and workspace"),
    ("terminal/output", "terminal.go", "TestTerminalOutputAndDescendants", "owned bounded tail"),
    ("terminal/wait_for_exit terminal/kill terminal/release", "terminal.go", "TestTerminalCancelWaitAndRelease", "owned handle"),
    ("tool_call/cancel terminal/cancel", "items.go", "TestLiveItemPatchesAndChildCancellation", "per-item marker"),
)
METHOD = {m: (source, fixture, gate) for group, source, fixture, gate in GROUPS for m in group.split()}


def go_evidence(paths):
    cases = collections.defaultdict(set)
    for path in paths:
        completed = False
        with path.open(encoding="utf-8") as stream:
            for line in stream:
                event = json.loads(line)
                if event.get("Package") != "gemini-server/pkg/acp":
                    continue
                outcome = event["Action"]
                if "Test" in event and outcome in {"skip", "pass", "fail"}:
                    cases[event["Test"]].add(outcome)
                if "Test" not in event and outcome in {"pass", "fail"}:
                    completed = outcome == "pass"
        if not completed:
            raise ValueError("failed or incomplete ACP test stream")
    return cases


def ownership(schema):
    definitions = schema["$defs"]
    parents = collections.defaultdict(set)
    refs = {name: {ref.rsplit("/", 1)[-1] for path, ref in ledger.walk(node)
                   if path.endswith("/$ref")} for name, node in definitions.items()}
    for name, node in definitions.items():
        method = node.get("x-method")
        if not method:
            continue
        todo = [name]
        while todo:
            key = todo.pop()
            if method in parents[key]:
                continue
            parents[key].add(method)
            todo.extend(refs[key])
    return parents


def protocol(root, evidence):
    rows, lock = ledger.load(root)
    if lock != compatibility.read(ledger.ROOT / "lock.json"):
        raise ValueError("inventory has drifted")
    owners = {v: ownership(compatibility.read(root / v / "schema.json")) for v in ledger.PINS}
    methods = {name.split("/", 3)[-1] for name in rows if name.startswith(("v1/method/", "v2/method/"))}
    if methods != set(METHOD):
        raise ValueError("method missing or retired: " + str(methods ^ set(METHOD)))
    for key, row in sorted(rows.items()):
        draft = key.startswith("experimental/")
        v, kind, *path = key.removeprefix("experimental/").split("/")
        related = set()
        if not draft:
            if kind == "method":
                related.add("/".join(path[1:]))
            elif kind == "definition":
                related = owners[v].get(path[0], set())
        names = sorted(related)
        components = sorted({METHOD[m][0] for m in names})
        checks = sorted({METHOD[m][1] for m in names})
        fence = None
        if kind == "method" and not draft:
            case = f"TestBaselineMethodFence/{v}/{row['side']}/{names[0]}"
            fence = {"test": case, "outcomes": sorted(evidence.get(case, ()))}
        yield dict(id=key, tag=ledger.PINS[v], directionCheck=fence, owner=row["owner"], recipient=row["side"],
                   ruleHash=ledger.digest(ledger.canonical(row["rule"]).encode()),
                   kind=kind, methods=names, handlers=components, gates=sorted({METHOD[m][2] for m in names}),
                   scenario=row["fixture"], relatedChecks={t: sorted(evidence.get(t, ())) for t in checks},
                   status="disabled" if draft else "unverified", reference="docs/acp_docs/EVIDENCE.md#acp22")


def registry(path):
    """Validate the publication shape as inert data. Never resolve a route."""
    if path.stat().st_size > 4 << 20:
        raise ValueError("oversize registry")
    data = compatibility.read(path)
    if data["version"] != "1.0.0" or not isinstance(data["agents"], list):
        raise ValueError("unsupported registry")
    def https(value):
        url = urlsplit(value)
        return url.scheme == "https" and url.hostname and not url.username and not url.password
    result = {}
    for item in data["agents"]:
        key = item["id"]
        if not re.fullmatch(r"[a-zA-Z0-9_.-]{1,128}", key) or key in result:
            raise ValueError("invalid registry identity")
        if not item["authors"] or not item["license"] or not https(item["license_url"]) or "preview" in item:
            raise ValueError("check license, channel and attribution: " + key)
        if not all(isinstance(item[k], str) and 0 < len(item[k]) <= 256 for k in ["name", "version"]):
            raise ValueError("invalid metadata: " + key)
        routes = item["distribution"]
        if not routes or set(routes) - {"binary", "npx", "uvx"}:
            raise ValueError("unreviewed route: " + key)
        for kind, options in routes.items():
            if not isinstance(options, dict) or not options:
                raise ValueError("missing route: " + key)
            for route in options.values() if kind == "binary" else [options]:
                if kind == "binary":
                    if not https(route["archive"]) or not isinstance(route["cmd"], str) or not route["cmd"]:
                        raise ValueError("bad archive: " + key)
                    if "sha256" in route and not re.fullmatch("[a-fA-F0-9]{64}", route["sha256"]):
                        raise ValueError("bad digest: " + key)
                elif not isinstance(route["package"], str) or not route["package"]:
                    raise ValueError("missing package: " + key)
                if not isinstance(route.get("args", []), list) or not all(isinstance(x, str) for x in route.get("args", [])):
                    raise ValueError("unrecognized arguments: " + key)
                if not isinstance(route.get("env", {}), dict) or not all(isinstance(x, str) for x in route.get("env", {}).values()):
                    raise ValueError("unrecognized environment: " + key)
        result[key] = item
    return result


def combinations(agents):
    """Enumerate routes without assigning provider or login support by name."""
    for agent in agents:
        if agent["source"] != "registry" or agent["release"] is None:
            continue
        for kind in agent["distributions"]:
            hosts = agent["targets"] if kind == "binary" else ["host-unverified"]
            for host in hosts:
                for v in ledger.PINS:
                    yield dict(id=agent["id"], version=agent["release"], route=kind, target=host,
                               digest=("missing" if host in agent["missingDigest"] else "listed")
                               if kind == "binary" else "not applicable",
                               dialect=v, account="not examined", operation="first useful answer",
                               result="untested")


def inventory(candidate):
    pinned = catalog.BUNDLE / "registry.json"
    registry(pinned)
    if candidate:
        registry(candidate)
    base = {a["id"]: a for a in catalog.rows(pinned)}
    newer = {a["id"]: a for a in catalog.rows(candidate)} if candidate else None
    for key in sorted(set(base) | set(newer or {})):
        row = base.get(key)
        other = newer.get(key) if newer is not None else None
        delta = ("not compared" if newer is None else "added" if not row else "removed" if not other
                 else "changed" if row != other else "same")
        yield dict(source="registry", id=key, release=row["release"] if row else None,
                   candidate=other["release"] if other else None, change=delta,
                   distributions=row["distributions"] if row else [], targets=row["binary"] if row else [],
                   missingDigest=row["missing"] if row else [], runtime="untested")
    seen = set()
    for line in (catalog.BUNDLE / "directory.tsv").read_text().splitlines():
        name, url = line.split("\t")
        key = ledger.digest(url.encode())[:24]
        if key in seen or not url.startswith("https://"):
            raise ValueError("invalid directory reference")
        seen.add(key)
        yield dict(source="directory", id=key, name=name, runtime="untested")


def summarize(rows, agents):
    counts = collections.Counter()
    passed = collections.Counter()
    for row in rows:
        if row["directionCheck"] and row["directionCheck"]["outcomes"] == ["pass"]:
            passed[row["id"].split("/", 1)[0]] += 1
        counts[(row["id"].split("/", 1)[0], row["kind"])] += 1
    return {
        "registry": sum(a["source"] == "registry" and a["release"] is not None for a in agents),
        "directory": sum(a["source"] == "directory" for a in agents),
        "methodDirectionAndGenerationChecks": dict(passed),
        "untriedRouteDialectPairs": sum(1 for _ in combinations(agents)),
        "changes": dict(collections.Counter(a["change"] for a in agents if a["source"] == "registry")),
        "byVersion": {v: {kind: n for (side, kind), n in sorted(counts.items()) if side == v}
                      for v in ("v1", "v2", "experimental")},
        "verifiedRegistryWorkflows": 0, "independentUsers": 0,
    }


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--protocol", type=Path, default=ledger.ROOT / "spec")
    cli.add_argument("--candidate", type=Path)
    cli.add_argument("--go", type=Path, action="append", default=[])
    cli.add_argument("--show", choices=["summary", "rows", "agents", "methods", "combinations"], default="summary")
    args = cli.parse_args()
    rows = protocol(args.protocol, go_evidence(args.go))
    agents = list(inventory(args.candidate))
    if args.show == "summary":
        print(ledger.canonical(summarize(rows, agents)))
    else:
        data = {"agents": agents, "combinations": combinations(agents)}.get(args.show, rows)
        for item in data:
            if args.show == "methods" and (item["kind"] != "method" or item["status"] == "disabled"):
                continue
            print(ledger.canonical(item))


if __name__ == "__main__":
    main()
