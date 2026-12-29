"""Offline review of experimental surfaces and schema/prose drift. No peer IO."""
import argparse
import json
from pathlib import Path

import ledger

# Each key has its own fixture switch. The flags affect offline playback only.
# No input to this script can alter a production allowlist or a user profile.
METHODS = {
    "agentMethods": "session/fork session/archive session/unarchive session/status quota/status "
                    "providers/list providers/set providers/disable mcp/message",
    "clientMethods": "quota/status_update mcp/message",
    "proxyMethods": "proxy/initialize proxy/successor",
}
COMMON = """agent.providers agent.quota client.session.promptSuggestions
client.session.promptSuggestions.audio client.session.promptSuggestions.embeddedContext
client.session.promptSuggestions.image"""
GATES = {
    "v1": """agent.mcpCapabilities agent.mcpCapabilities.acp agent.sessionCapabilities.archive
    agent.sessionCapabilities.fork agent.sessionCapabilities.status client.session.cursors
    client.session.tokenUsage client.subagents""",
    "v2": """agent.session.archive agent.session.fork agent.session.mcp.acp agent.session.prompt.skill
    agent.session.prompt.skill.inline agent.session.status client.session client.session.commands
    client.session.commands.skill client.session.rewind""",
}
VARIANTS = {
    "SessionUpdate": "cursor_update prompt_suggestions_update token_usage",
    "McpServer": "acp",
    "LlmProtocol": "anthropic azure bedrock openai vertex",
    "QuotaPoolState": "available exhausted unavailable",
    "QuotaMeterStatus": "exceeded ok warning",
    "SessionStatus": "open saved",
    "ErrorCode": "-32003 -32004",
    "CursorAnchor": "agent_message agent_thought compaction session_message tool_call user_message",
    "CursorAnchorPosition": "after before",
    "SessionArchiveFilter": "exclude include only",
}


def reviewed(v):
    keys = {"gate/" + name for name in (COMMON + " " + GATES[v]).split()}
    for side, names in METHODS.items():
        keys.update("method/" + side + "/" + name for name in names.split())
    for kind, names in VARIANTS.items():
        keys.update("variant/" + kind + "/" + name for name in names.split())
    if v == "v2":
        keys.update(("method/agentMethods/session/rewind", "variant/SessionUpdate/session_rewound",
                     "variant/AvailableCommand/skill", "variant/ContentBlock/skill"))
    return {v + "/" + k for k in keys}


def read(path):
    if path.stat().st_size > 16 << 20:
        raise ValueError("oversize review input")
    return json.loads(path.read_bytes(), object_pairs_hook=ledger.unique_object)


def variants(schema):
    return {f"variant/{name}/{value}" for name, node in schema["$defs"].items()
            for path, value in ledger.walk(node) if path.endswith("/const") or "/enum/" in path}


def surfaces(root, rows):
    result = {key.removeprefix("experimental/") for key in rows if key.startswith("experimental/")
              and key.split("/")[2] in ("gate", "method")}
    for v in ledger.PINS:
        before, after = (variants(read(root / v / name)) for name in ("schema.json", "schema.unstable.json"))
        result.update(v + "/" + key for key in before ^ after)
    return result


def decision(key):
    if "/method/proxy" in key or "/mcp/" in key or "/McpServer/" in key:
        return "transport refused"
    if "/method/agent" in key:
        return "no outgoing call"
    if "/method/client" in key:
        return "reject request or ignore notification"
    if "/gate/" in key:
        return "no additional authority"
    if "/SessionUpdate/" in key:
        return "inert update"
    return "no new semantics"


def sample(key):
    """A minimal negative fixture. Data only, never sent to a real agent."""
    version, kind, name = key.split("/", 2)
    if kind == "method":
        side, method = name.split("/", 1)
        return {"recipient": side, "frame": {"jsonrpc": "2.0", "id": "probe", "method": method,
                "params": {"sessionId": "fixture"}}}
    if kind == "gate":
        side, *path = name.split(".")
        marker = {}
        for field in reversed(path):
            marker = {field: marker}
        return {"side": side, "capabilities": marker}
    _, tag = name.split("/", 1)
    return {"definition": name.split("/")[0], "value": int(tag) if tag.startswith("-") else tag}


def matrix(root, selected=()):
    rows, lock = ledger.load(root)
    expected = set().union(*(reviewed(v) for v in ledger.PINS))
    actual = surfaces(root, rows)
    if actual != expected:
        raise ValueError(f"unreviewed change: {sorted(actual ^ expected)}")
    if lock != read(ledger.ROOT / "lock.json"):
        raise ValueError("unreviewed structural or prose change")
    enabled = set(selected)
    if enabled - expected:
        raise ValueError("unknown fixture")
    for key in sorted(actual):
        yield {"id": key, "fixture": "T20/" + key, "play": key in enabled,
               "production": False, "fallback": decision(key),
               "input": sample(key) if key in enabled else None}


def obligations(root):
    """Use the pinned semantic rules unless an independent candidate supplies its own."""
    file = root / "obligations.json"
    rules = read(file) if file.exists() else ledger.RULES
    result = {}
    for v, phase, trace, text in rules:
        if v not in ("both", *ledger.PINS) or not all(isinstance(i, str) and i for i in (phase, trace, text)):
            raise ValueError("malformed prose rule")
        key = f"{v}/ACP{phase}/{trace}/{ledger.digest(text.encode())}"
        if key in result:
            raise ValueError("duplicate prose rule")
        result[key] = True
    return result


def compare(candidate):
    root = ledger.ROOT / "spec"
    rows, lock = ledger.load(root)
    if lock != read(ledger.ROOT / "lock.json"):
        raise ValueError("review the baseline lock first")
    # Reject a higher major before interpreting any of its fields.
    for v in ledger.PINS:
        for suffix in ("", ".unstable"):
            path = candidate / v / ("meta" + suffix + ".json")
            if read(path)["version"] != int(v[1:]):
                yield {"category": "unsupported major", "id": str(path.relative_to(candidate))}
                return
    newer, other = ledger.load(candidate)
    for key, old, new in ledger.delta(rows, newer):
        change = "added" if old is None else "retired" if new is None else "changed"
        kind = "prose" if key.endswith(("/description", "/examples")) else "schema"
        yield {"category": kind, "id": key, "change": change}
    for key, old, new in ledger.delta(obligations(root), obligations(candidate)):
        yield {"category": "obligation", "id": key, "change": "added" if old is None else "retired"}
    for key, _, _ in ledger.delta(lock["sha256"], other["sha256"]):
        yield {"category": "source", "id": key}


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    mode = cli.add_mutually_exclusive_group()
    mode.add_argument("--compare", type=Path)
    mode.add_argument("--probe", action="append", help="select a named offline fixture, repeatable")
    mode.add_argument("--obligations", action="store_true")
    args = cli.parse_args()
    if args.obligations:
        print(json.dumps(ledger.RULES, indent=2))
        return
    result = list(compare(args.compare) if args.compare else matrix(ledger.ROOT / "spec", args.probe or ()))
    for row in result:
        print(ledger.canonical(row))
    if args.compare and result:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
