"""Exercise a locally built bridge with a fresh test home and no vendor agents."""
import contextlib
import http.client
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import uuid


class Host:
    def __init__(self, port, home):
        self.port = port
        self.token = Path(home, ".antigem_bridge", "csrf_token.txt")

    def post(self, action, authenticated=True, expect=200, **fields):
        headers = {"Content-Type": "application/json"}
        if authenticated:
            headers["x-ag" + self.token.read_text().strip() + "_9qx"] = "1"
        with contextlib.closing(http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)) as conn:
            conn.request("POST", "/api/acp/" + action, json.dumps({"contract": 1, **fields}), headers)
            res = conn.getresponse()
            if res.status != expect or res.getheader("Access-Control-Allow-Origin") is not None:
                raise RuntimeError(f"{action}: unexpected HTTP status or CORS ({res.status})")
            return json.loads(res.read())


@contextlib.contextmanager
def isolated(binary, *, fixture_home=None, preview_off=False, held=False):
    # Rehearsal can reuse its own closed disposable home. No operator
    # profile path is accepted by the command-line interfaces.
    location = tempfile.TemporaryDirectory() if fixture_home is None else contextlib.nullcontext(fixture_home)
    with location as home:
        home = str(Path(home).resolve(strict=True))
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            port = s.getsockname()[1]
        host = Host(port, home)
        argv = [str(Path(binary).resolve(strict=True)), "--bind", "127.0.0.1", "--port", str(port),
                "--no-hub", "--no-opencode", "--no-claude", "--no-codex", "--no-dsh", "--no-agy-patch"]
        environment = {"HOME": home, "PATH": os.defpath}
        if preview_off:
            environment["ANTIGEM_ACP_DISABLE_PREVIEW"] = "1"
        if held:
            environment["ANTIGEM_ACP_HOLD"] = '[{"operation":"all"}]'
        proc = subprocess.Popen(argv, cwd=home, env=environment,
                                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            for _ in range(150):
                if proc.poll() is not None:
                    raise RuntimeError("bridge exited before ready")
                try:
                    host.post("inspect", authenticated=False, expect=401)
                    break
                except ConnectionRefusedError:
                    time.sleep(0.04)
            else:
                raise RuntimeError("bridge never ready")
            host.pid = proc.pid
            yield host
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
                raise


def check(host, dialect=1, observe=None):
    if "fixture" not in host.post("inspect")["profiles"]:
        raise RuntimeError("offline example missing")
    chat = "acp-" + str(uuid.uuid4())
    stamp = host.post("review", chat=chat, dialect=dialect)["id"]
    host.post("start", review=stamp, trust=False, expect=403)
    bound = host.post("start", review=stamp, trust=True)
    viewer = bound["viewer"]
    if bound["version"] != dialect or viewer["chat"] != chat:
        raise RuntimeError("wrong binding")
    if observe:
        observe("ready")
    host.post("heartbeat", viewer=viewer)
    host.post("detach", viewer=viewer)
    host.post("snapshot", viewer=viewer, expect=409)
    current = host.post("attach", viewer=viewer)
    if viewer["generation"] != current["generation"] or viewer["lease"] == current["lease"]:
        raise RuntimeError("unexpected lease")
    if observe:
        observe("reattached")
    after = {"generation": current["generation"], "seq": 0}
    for choice in ("allow_once", "reject_once", "cancel"):
        nonce = str(uuid.uuid4())
        host.post("prompt", viewer=current, nonce=nonce, text="Synthetic test")
        host.post("prompt", viewer=current, nonce=nonce, text="Synthetic test", expect=409)
        outcome, text, tickets, tools = None, [], [], []
        while outcome is None:
            updates = host.post("events", viewer=current, after=after)
            if not updates:
                raise RuntimeError("no turn events")
            for event in updates:
                if event["generation"] != after["generation"] or event["seq"] != after["seq"] + 1:
                    raise RuntimeError("cursor gap")
                after["seq"] = event["seq"]
                if event["kind"] == "request":
                    tickets.append(event["ticket"])
                    if choice == "cancel":
                        host.post("cancel", viewer=current, nonce=nonce)
                    else:
                        host.post("decide", viewer=current, ticket=tickets[-1], choice=choice)
                elif event["kind"] == "notification":
                    update = event["params"]["update"]
                    if update["sessionUpdate"] == "agent_message_chunk":
                        text.append(update["content"]["text"])
                    if update["sessionUpdate"].startswith("tool_call"):
                        tools.append(update["status"])
                elif event["kind"] == "turn_end":
                    if event["params"]["nonce"] != nonce:
                        raise RuntimeError("wrong recipient")
                    outcome = event["params"]["stopReason"]
        if len(tickets) != 1 or outcome != ("cancelled" if choice == "cancel" else "end_turn"):
            raise RuntimeError("wrong result")
        if choice != "cancel" and (len(text) != 2 or tools != ["pending", "completed" if choice == "allow_once" else "failed"]):
            raise RuntimeError("missing text or tool update")
        if observe:
            observe(choice)
        if host.post("receipt", viewer=current, nonce=nonce)["state"] != outcome:
            raise RuntimeError("lost receipt")
    host.post("stop", viewer=current)
    host.post("snapshot", viewer=current, expect=409)


if __name__ == "__main__":
    with isolated(sys.argv[1]) as local:
        check(local)
        check(local, 2)
    print("Private ACP host lifecycle passed.")
