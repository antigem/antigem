"""AntiGem Tailscale pairing door: pairs the server owner's phone once, over Tailscale Serve.

setup.sh runs this as the transient systemd service antigem-tailscale-pair behind:
    tailscale serve --bg --set-path /antigem-tailscale-pair unix:<socket>

    python3 -I pair.py SOCKET META_JSON OWNER_FILE RUN_USER SECONDS

Tailscale Serve sets Tailscale-User-Login on every request (and strips any copy sent by
the caller); Funnel requests and tagged devices get none. Only the owner account in
OWNER_FILE can install its phone's SSH public key and receive the bridge token, URLs,
and SSH host keys. After one successful pairing (or SECONDS), the process exits and
systemd removes its Serve path and files. Standard library only.
"""
import glob
import json
import os
import pwd
import socketserver
import sys
import time
from email.header import decode_header, make_header
from http.server import BaseHTTPRequestHandler

sock_path, meta_path, owner_path, run_user, seconds = (
    sys.argv[1],
    sys.argv[2],
    sys.argv[3],
    sys.argv[4],
    int(sys.argv[5]),
)

MAX_BODY_BYTES = 8192
ALLOWED_KEY_PREFIXES = ("ecdsa-sha2-", "ssh-ed25519 ", "ssh-rsa ")

with open(owner_path, encoding="utf-8") as f:
    OWNER = f.read().strip().lower()

with open(meta_path, encoding="utf-8") as f:
    META = json.load(f)

USER_INFO = pwd.getpwnam(run_user)
paired = False


def login_of(value):
    try:
        return str(make_header(decode_header(value))).strip().lower()
    except Exception:
        return ""


def read_token(path):
    if not path or not os.path.isfile(path):
        return ""
    with open(path, encoding="utf-8") as f:
        return f.read().strip()


def read_host_keys():
    keys = []
    for path in sorted(glob.glob("/etc/ssh/ssh_host_*_key.pub")):
        try:
            with open(path, encoding="utf-8") as f:
                parts = f.read().strip().split()
            if len(parts) >= 2 and parts[0] and parts[1]:
                keys.append({"type": parts[0], "key": parts[1]})
        except Exception:
            continue
    return keys


def install_authorized_key(pubkey):
    ssh_dir = os.path.join(USER_INFO.pw_dir, ".ssh")
    auth_keys = os.path.join(ssh_dir, "authorized_keys")
    os.makedirs(ssh_dir, mode=0o700, exist_ok=True)
    os.chmod(ssh_dir, 0o700)
    os.chown(ssh_dir, USER_INFO.pw_uid, USER_INFO.pw_gid)

    existing = ""
    if os.path.isfile(auth_keys):
        with open(auth_keys, encoding="utf-8") as f:
            existing = f.read()

    key_blob = " ".join(pubkey.split()[:2])
    already_present = any(
        " ".join(line.strip().split()[:2]) == key_blob
        for line in existing.splitlines()
        if line.strip() and not line.strip().startswith("#")
    )
    if not already_present:
        with open(auth_keys, "a", encoding="utf-8") as f:
            if existing and not existing.endswith("\n"):
                f.write("\n")
            f.write(pubkey.strip() + "\n")
    os.chmod(auth_keys, 0o600)
    os.chown(auth_keys, USER_INFO.pw_uid, USER_INFO.pw_gid)


class Door(BaseHTTPRequestHandler):
    timeout = 5

    def do_POST(self):
        global paired
        funnel = self.headers.get("Tailscale-Funnel-Request")
        if funnel or not OWNER or login_of(self.headers.get("Tailscale-User-Login", "")) != OWNER:
            self.log_message("refused device not signed in as owner account")
            self.answer(403, {"error": "not_owner"})
            return

        length_raw = self.headers.get("Content-Length", "0")
        try:
            length = int(length_raw)
        except ValueError:
            self.answer(400, {"error": "bad_length"})
            return
        if length < 0 or length > MAX_BODY_BYTES:
            self.answer(413, {"error": "body_too_large"})
            return

        raw = self.rfile.read(length) if length > 0 else b"{}"
        try:
            payload = json.loads(raw.decode("utf-8"))
        except Exception:
            self.answer(400, {"error": "invalid_json"})
            return

        pubkey = str(payload.get("publicKey", "")).strip()
        if (
            not pubkey
            or "\n" in pubkey
            or "\r" in pubkey
            or not pubkey.startswith(ALLOWED_KEY_PREFIXES)
        ):
            self.answer(400, {"error": "invalid_public_key"})
            return

        token = read_token(META.get("tokenFile", ""))
        if not token:
            self.answer(503, {"error": "no_token"})
            return

        host_keys = read_host_keys()
        if not host_keys:
            self.answer(503, {"error": "no_ssh_host_keys"})
            return

        try:
            install_authorized_key(pubkey)
        except Exception as exc:
            self.log_message("failed to install authorized_keys: %s", exc)
            self.answer(500, {"error": "ssh_key_install_failed"})
            return

        resp = {
            "serverName": META.get("serverName", ""),
            "dnsName": META.get("dnsName", ""),
            "bridgeUrl": META.get("bridgeUrl", ""),
            "hubUrl": META.get("hubUrl", ""),
            "sshHost": META.get("sshHost", ""),
            "sshPort": int(META.get("sshPort", 22)),
            "sshUser": META.get("sshUser", run_user),
            "token": token,
            "hostKeys": host_keys,
            "bridgeBin": META.get("bridgeBin", ""),
            "agyBin": META.get("agyBin", ""),
            "claudeBin": META.get("claudeBin", ""),
            "openCodeBin": META.get("openCodeBin", ""),
            "codexBin": META.get("codexBin", ""),
        }
        self.answer(200, resp)
        paired = True
        self.log_message("paired owner phone successfully; closing")

    def do_GET(self):
        self.answer(405, {"error": "use_post"})

    def answer(self, code, body):
        data = json.dumps(body).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def address_string(self):
        return "tailscale-serve"

    def log_message(self, fmt, *args):
        sys.stderr.write("antigem-tailscale-pair: " + (fmt % args) + "\n")


os.umask(0o077)
if os.path.exists(sock_path):
    os.unlink(sock_path)
deadline = time.monotonic() + seconds
with socketserver.UnixStreamServer(sock_path, Door) as server:
    while not paired:
        left = deadline - time.monotonic()
        if left <= 0:
            break
        server.timeout = left
        server.handle_request()
