"""Exercise reviewed model-free SDK examples against a disposable bridge."""
from pathlib import Path
import argparse
import json
import tempfile
import uuid

import smoke


def check(host, project, program, dialect, coder):
    doc = {"formatVersion": 1, "label": "SDK test", "program": str(program.resolve(strict=True)),
           "args": [], "cwd": "${workspace.path}", "account": "no-login",
           "protocol": {"preferred": dialect, "allowed": [dialect]}}
    profile = {"id": str(uuid.uuid4()), "revision": 1, "document": doc, "project": str(project)}
    report = host.post("profile_preflight", input=profile)
    if report.get("issues"):
        raise RuntimeError("preflight", [i["code"] for i in report["issues"]])
    fields = dict(input=profile, fingerprint=report["fingerprint"])
    chat = "acp-" + str(uuid.uuid4())
    plan = host.post("profile_chat_review", chat=chat, **fields)
    if plan["program"] != doc["program"] or plan["args"] or plan["workspace"] != str(project):
        raise RuntimeError("launch changed")
    started = host.post("profile_start", review=plan["id"], trust=True, **fields)
    viewer = started["viewer"]
    if started["version"] != dialect or viewer["chat"] != chat or not started.get("session"):
        raise RuntimeError("unexpected negotiation")
    setup = host.post("session_initial", viewer=viewer)
    cursor = setup["cursor"]
    negotiated = host.post("compatibility", viewer=viewer)
    can_list = "session/list" in negotiated["capabilities"]
    if can_list != (dialect == 2 or coder):
        raise RuntimeError("wrong listing gate")
    if can_list:
        host.post("session_list", viewer=viewer, expect=403)
        page = host.post("session_list", viewer=viewer, nonce=str(uuid.uuid4()))
        if [e["sessionId"] for e in page["sessions"]] != [started["session"]]:
            raise RuntimeError("unrelated history")
    outcomes = []
    for index in range(2):
        prompt = f"synthetic-{index}"
        nonce = str(uuid.uuid4())
        host.post("prompt", viewer=viewer, text=prompt, nonce=nonce)
        ended, chunks, decisions, insertions = [], [], 0, 0
        for _ in range(128):
            for event in host.post("events", viewer=viewer, after=cursor):
                if event["generation"] != cursor["generation"] or event["seq"] != cursor["seq"] + 1:
                    raise RuntimeError("not a prefix")
                cursor["seq"] = event["seq"]
                kind = event["kind"]
                if kind == "turn_end":
                    if event["params"]["nonce"] != nonce:
                        raise RuntimeError("wrong turn")
                    ended.append(event["params"]["stopReason"])
                if kind == "inserted":
                    insertions += 1
                if kind == "notification" and event["method"] == "session/update":
                    change = event["params"]["update"]
                    if change["sessionUpdate"] == "agent_message_chunk":
                        chunks.append(change["content"]["text"])
                if kind == "request":
                    if not coder or event["method"] != "session/request_permission":
                        raise RuntimeError("unexpected callback")
                    pending = host.post("decisions", viewer=viewer)["pending"]
                    if len(pending) != 1 or pending[0]["ticket"] != event["ticket"]:
                        raise RuntimeError("wrong permission")
                    question = pending[0]
                    if not any(o["optionId"] == "reject" and o["kind"] == "reject_once"
                               for o in question["options"]):
                        raise RuntimeError("demo rejection unavailable")
                    host.post("decision_answer", viewer=viewer, ticket=event["ticket"], trust=True,
                              answer={"proof": question["proof"], "action": "select", "option": "reject"})
                    decisions += 1
            if ended:
                break
        if ended != ["end_turn"] or not chunks or decisions != int(coder) or insertions != int(dialect == 2):
            raise RuntimeError("turn mismatch", ended, len(chunks), decisions, insertions)
        if not coder and "".join(chunks) != f"v{dialect} echo: {prompt}":
            raise RuntimeError("wrong content")
        if host.post("receipt", viewer=viewer, nonce=nonce)["state"] != "end_turn":
            raise RuntimeError("missing receipt")
        outcomes.append(dict(chunks=len(chunks), rejected=decisions, inserted=insertions))
    host.post("stop", viewer=viewer)
    host.post("snapshot", viewer=viewer, expect=409)
    if list(project.iterdir()):
        raise RuntimeError("unexpected workspace change")
    return dict(peer="coder" if coder else "ironpark", dialect=dialect, listed=can_list, turns=outcomes)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("bridge", "ironpark", "coder"):
        parser.add_argument("--"+name, type=Path, required=True)
    args = parser.parse_args()
    failures = 0
    for peer, dialect, coder in [(args.ironpark, 1, False), (args.ironpark, 2, False), (args.coder, 1, True)]:
        try:
            with tempfile.TemporaryDirectory() as tmp, smoke.isolated(args.bridge) as host:
                print(json.dumps(check(host, Path(tmp).resolve(), peer, dialect, coder)), flush=True)
        except Exception as error:
            print("failed", "coder" if coder else "ironpark", dialect, type(error).__name__, str(error)[:120])
            failures += 1
    raise SystemExit(int(failures != 0))
