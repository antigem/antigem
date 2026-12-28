"""Derive the ACP compatibility ledger offline. No third-party modules or network."""
import argparse
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PINS = {"v1": "schema-v1.39.1", "v2": "schema-v2.0.0-beta.9"}
# Each side is the recipient in the published method map.
PHASES = {
    "02": "initialize $/cancel_request",
    "04": "session/new session/prompt session/cancel",
    "09": "authenticate logout auth/login auth/logout auth/status auth/status_update",
    "10": "session/load session/list session/close session/delete session/set_title session/resume",
    "11": "session/set_config_option session/set_mode session/options",
    "12": "session/update",
    "13": "session/request_permission elicitation/create elicitation/complete",
    "14": "fs/read_text_file fs/write_text_file",
    "15": "terminal/create terminal/output terminal/kill terminal/release terminal/wait_for_exit tool_call/cancel terminal/cancel",
}
OWNERS = {m: k for k, methods in PHASES.items() for m in methods.split()}
# Prose and ordering requirements invisible to structural JSON schema comparisons.
RULES = (
    ("both", "02", "W01", "Both directions may use the same ID. Preserve string versus numeric identity."),
    ("both", "02", "W02", "Only use the negotiated dialect. Omitted capabilities grant nothing."),
    ("v1", "04", "W03", "Cancel pending foreground permissions when sending session/cancel."),
    ("v1", "04", "W03", "The final prompt response ends the turn. An interrupted write may have taken effect."),
    ("v2", "05", "W04", "Prompt insertion and idle can arrive in either order. Deduplicate by message ID."),
    ("v2", "05", "W05", "Distinguish held, cancelled and inserted prompts. No automatic resend after loss."),
    ("v2", "05", "W06", "An idle snapshot can include active background work. Do not infer a second completion."),
    ("both", "10", "W07", "Replay never re-executes effects or approvals. Confirm attachment independently."),
    ("v2", "10", "W07", "Track replay markers by session and reacquire current activity before release."),
    ("v2", "12", "W08", "Apply chunks in order and distinguish omission, null and replacement."),
    ("both", "11", "W09", "The setup response replaces provisional settings. Disclose rejected choices."),
    ("both", "17", "W10", "Announce children first. No inherited permission to prompt an agent-owned child."),
    ("both", "17", "W10", "Ancestor cost includes descendants. Never add the breakdown again."),
    ("both", "13", "W12", "Bind decisions to a live caller and the exact request. Never prefetch auth URLs."),
    ("both", "14", "W13", "Do not serve an unadvertised callback or apply an edit after its scope changes."),
    ("v1", "15", "W14", "Killing a job, releasing its handle and cancelling a wait are different operations."),
    ("both", "09", "W15", "Status replaces the connection snapshot. Revalidate accounts before dispatch."),
    ("both", "20", "W16", "Unknown or experimental data cannot enable an operation."),
)


def canonical(value):
    return json.dumps(value, sort_keys=True, ensure_ascii=False, separators=(",", ":"))


def digest(data):
    return hashlib.sha256(data).hexdigest()


def unique_object(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError(f"duplicate key {key}")
        obj[key] = value
    return obj


def walk(node, path=""):
    """Keep paths stable when a new tagged alternative is inserted or reordered."""
    if isinstance(node, dict):
        if not node:
            yield path, {}
        for key, value in sorted(node.items()):
            key = key.replace("~", "~0").replace("/", "~1")
            yield from walk(value, f"{path}/{key}")
    elif isinstance(node, list):
        if not node:
            yield path, []
        tags = set()
        for i, value in enumerate(node):
            label = str(i)
            if isinstance(value, dict):
                label = value.get("title") or label
                for prop, spec in value.get("properties", {}).items():
                    if isinstance(spec, dict) and "const" in spec:
                        label = f"{prop}={spec['const']}"
                        break
            if label in tags:
                label = f"{label}:{i}"
            tags.add(label)
            yield from walk(value, f"{path}/{label}")
    else:
        yield path, node


def capability_paths(defs):
    def visit(name, prefix, seen):
        if name in seen:
            return
        for field, obj in defs.get(name, {}).get("properties", {}).items():
            if field == "_meta":
                continue
            path = f"{prefix}.{field}"
            yield path, obj
            for key, ref in walk(obj):
                if key.endswith("/$ref"):
                    yield from visit(ref.rsplit("/", 1)[-1], path, seen | {name})

    for root in ("Agent", "Client"):
        yield from visit(root + "Capabilities", root.lower(), set())


def inventory(version, schema, meta):
    if type(meta["version"]) is not int or meta["version"] != int(version[1:]):
        raise ValueError("wrong protocol version")
    result = {}
    defs = schema["$defs"]

    def emit(key, value, phase="02", side="shared", fixture=None):
        key = version + "/" + key
        if key in result:
            raise ValueError(f"duplicate obligation {key}")
        result[key] = dict(owner="ACP" + phase, fixture=fixture or "T" + phase,
                           side=side, rule=value, status="pending")

    for name, table in meta.items():
        if name == "version":
            continue
        for symbol, method in table.items():
            phase = OWNERS.get(method, "20")
            if version == "v2" and phase == "04":
                phase = "05"
            emit(f"method/{name}/{method}", symbol, phase, name.removesuffix("Methods"))

    for name, node in defs.items():
        method = node.get("x-method")
        phase = OWNERS.get(method, "02") if method else "02"
        if version == "v2" and phase == "04":
            phase = "05"
        side = node.get("x-side", "shared")
        for path, value in walk(node):
            if path.endswith("/$ref") and (not value.startswith("#/$defs/") or value[8:] not in defs):
                raise ValueError(f"unresolved reference {value}")
            if path.endswith("/description") or path.endswith("/examples"):
                value = {"textDigest": digest(canonical(value).encode())}
            emit(f"definition/{name}{path}", value, phase, side)
    for path, value in walk({k: v for k, v in schema.items() if k != "$defs"}):
        emit("envelope" + path, value)
    for path, spec in capability_paths(defs):
        emit("gate/" + path, digest(canonical(spec).encode()), "02", path.split(".")[0])
    for v, phase, fixture, rule in RULES:
        if v in ("both", version):
            emit(f"prose/{fixture}/{digest(rule.encode())[:10]}", rule, phase, fixture=fixture)
    return result


def delta(old, new):
    for key in sorted(set(old) | set(new)):
        # JSON booleans and integers are distinct even though True == 1 in Python.
        if canonical(old.get(key)) != canonical(new.get(key)):
            yield key, old.get(key), new.get(key)


def load(root):
    rows, sources = {}, {}
    for v in PINS:
        base = {}
        for suffix in ("", ".unstable"):
            files = []
            for kind in ("schema", "meta"):
                path = f"{v}/{kind}{suffix}.json"
                raw = (root / path).read_bytes()
                sources[path] = digest(raw)
                files.append(json.loads(raw, object_pairs_hook=unique_object))
            incoming = inventory(v, *files)
            if not suffix:
                base = incoming
                rows.update(base)
            else:
                for key, before, after in delta(base, incoming):
                    rows["experimental/" + key] = dict(after or before, owner="ACP20", fixture="T20",
                                                         status="disabled", removed=after is None)
    return rows, {"tags": PINS, "sha256": sources, "count": len(rows),
                  "ledger": digest(canonical(rows).encode())}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    cmd = parser.add_mutually_exclusive_group()
    cmd.add_argument("--rows", action="store_true", help="emit a JSON line per obligation")
    cmd.add_argument("--compare", type=Path, help="directory with candidate v1/ and v2/ files")
    cmd.add_argument("--print-lock", action="store_true", help="print a proposed lock for review")
    args = parser.parse_args()
    rows, lock = load(ROOT / "spec")
    if args.print_lock:
        print(json.dumps(lock, indent=2))
        return
    if lock != json.loads((ROOT / "lock.json").read_bytes()):
        raise SystemExit("ACP inputs or obligations changed. Review the diff before moving the lock.")
    if args.rows:
        for key, row in sorted(rows.items()):
            print(canonical(dict(row, id=key)))
    elif args.compare:
        newer, _ = load(args.compare)
        changes = list(delta(rows, newer))
        for key, old, new in changes:
            print(canonical(dict(id=key, before=old, after=new)))
        raise SystemExit(int(bool(changes)))
    else:
        print(f"{len(rows)} obligations inventoried. This is not a conformance result.")


if __name__ == "__main__":
    main()
