"""Private bridge restart and downgrade rehearsal on disposable snapshots."""
import argparse
import hashlib
from pathlib import Path
import shutil
import tempfile
import uuid

import smoke


def manifest(folder):
    files = {}
    for path in sorted(folder.rglob("*")):
        if path.is_symlink():
            raise RuntimeError("unexpected link in test state")
        if path.is_file():
            files[path.relative_to(folder)] = hashlib.sha256(path.read_bytes()).digest()
    return files


def start(host, chat, version):
    plan = host.post("review", chat=chat, dialect=version)
    result = host.post("start", review=plan["id"], trust=True)
    if result["version"] != version or result["viewer"]["chat"] != chat:
        raise RuntimeError("version changed")
    return result["viewer"]


def pause_at_permission(host, viewer, nonce):
    host.post("prompt", viewer=viewer, nonce=nonce, text="synthetic interrupted turn")
    cursor = {"generation": viewer["generation"], "seq": 0}
    for _ in range(10):
        for event in host.post("events", viewer=viewer, after=cursor):
            cursor["seq"] = event["seq"]
            if event["kind"] == "request":
                return event["ticket"]
    raise RuntimeError("permission absent")


def run(before, after):
    with tempfile.TemporaryDirectory() as root:
        base = Path(root).resolve()
        clean, live, old_copy, rollback = (base / key for key in ("native", "candidate", "closed", "rollback"))
        clean.mkdir(mode=0o700)
        legacy = clean / "native-draft"
        legacy.write_text("synthetic draft")
        original = manifest(clean)
        shutil.copytree(clean, live)
        with smoke.isolated(before, fixture_home=live) as first:
            if (live / ".antigem_bridge/acp").exists():
                raise RuntimeError("passive inspection mutated ACP state")
            smoke.check(first, 1)
        shutil.copytree(live, old_copy)
        snapshot = manifest(old_copy)
        if not snapshot or original != manifest(clean):
            raise RuntimeError("backup not isolated")

        chat, nonce = "acp-" + str(uuid.uuid4()), str(uuid.uuid4())
        with smoke.isolated(after, fixture_home=live) as upgraded:
            smoke.check(upgraded, 2)
            viewer = start(upgraded, chat, 1)
            ticket = pause_at_permission(upgraded, viewer, nonce)
            # Close the service during review. No decision or resend.
        with smoke.isolated(after, fixture_home=live, preview_off=True) as restarted:
            restarted.post("snapshot", viewer=viewer, expect=409)
            restarted.post("review", chat="acp-"+str(uuid.uuid4()), dialect=2, expect=400)
            replacement = start(restarted, chat, 1)
            if replacement["generation"] == viewer["generation"]:
                raise RuntimeError("generation reused")
            if restarted.post("decisions", viewer=replacement).get("pending"):
                raise RuntimeError("approval replayed")
            restarted.post("decide", viewer=viewer, ticket=ticket, choice="allow_once", expect=409)
            receipt = restarted.post("receipt", viewer=replacement, nonce=nonce)["state"]
            if receipt != "unconfirmed":
                raise RuntimeError("unknown turn silently settled")
            restarted.post("prompt", viewer=replacement, nonce=nonce, text="synthetic interrupted turn", expect=409)
            restarted.post("stop", viewer=replacement)
            smoke.check(restarted, 1)
        with smoke.isolated(after, fixture_home=live, held=True) as paused:
            paused.post("inspect")
            for version in (1, 2):
                refused = paused.post("review", chat="acp-"+str(uuid.uuid4()), dialect=version, expect=409)
                if refused.get("error") != "release_held":
                    raise RuntimeError("wrong hold")
        with smoke.isolated(after, fixture_home=live) as resumed:
            current = start(resumed, chat, 1)
            if resumed.post("receipt", viewer=current, nonce=nonce)["state"] != "unconfirmed":
                raise RuntimeError("hold cleared a receipt")
            resumed.post("stop", viewer=current)
            smoke.check(resumed, 2)
        candidate = manifest(live)
        shutil.copytree(old_copy, rollback)
        with smoke.isolated(before, fixture_home=rollback) as reverted:
            smoke.check(reverted, 1)
        if snapshot != manifest(old_copy) or candidate != manifest(live) or original != manifest(clean):
            raise RuntimeError("a closed snapshot was modified")
        for directory in (live, rollback):
            if (directory / legacy.name).read_bytes() != legacy.read_bytes():
                raise RuntimeError("unrelated draft changed")
        print("Closed backups unchanged. Interrupted receipt held. Old viewer refused. V1 recovery passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("previous", type=Path)
    parser.add_argument("candidate", type=Path)
    args = parser.parse_args()
    run(args.previous, args.candidate)
