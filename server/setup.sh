#!/usr/bin/env bash
# One-command AntiGem Server + Tailscale Serve + One-Tap Pairing setup.
#
#   curl -fsSL https://raw.githubusercontent.com/traveler3022/antigem/feat/embedded-tailscale/server/setup.sh | sudo bash
#
# Options (after `bash -s --` when piping):
#   --user NAME        Linux user to run agy_ide_bridge as (default: SUDO_USER, else root)
#   --bridge-port N    Local bridge port on 127.0.0.1 (default: 1238 for debug; 1236 for release)
#   --hub-port N       Local AGY hub port on 127.0.0.1 (default: 1239 for debug; 1237 for release)
#   --https-port N     Tailscale Serve HTTPS port for bridge (default: 9443 so :443 stays free for Hermes/other apps)
#   --ssh-port N       SSH port advertised during pairing (default: auto-detected or 22)
#   --new-token        Regenerate the 12-char bridge security token (otherwise existing token is kept)
#   --off              Remove AntiGem Tailscale Serve rules and stop the bridge/pairing units
set -euo pipefail

ANTIGEM_SERVER_RAW="${ANTIGEM_SERVER_RAW:-https://raw.githubusercontent.com/traveler3022/antigem/feat/embedded-tailscale/server}"
SCRIPT_DIR=""
if [[ -n "${BASH_SOURCE[0]:-}" && -f "${BASH_SOURCE[0]}" ]]; then
  SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
fi

say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\n\033[1;31mStopped:\033[0m %s\n' "$*" >&2; exit 1; }

BRIDGE_PORT=1238
HUB_PORT=1239
BRIDGE_HTTPS_PORT=9443
HUB_TCP_PORT=8443
SSH_PORT=""
RUN_USER=""
NEW_TOKEN=0
OFF_MODE=0
PAIR_SECONDS=900

while [[ $# -gt 0 ]]; do
  case "$1" in
    --user)        RUN_USER="${2:-}"; shift 2 ;;
    --bridge-port) BRIDGE_PORT="${2:-}"; shift 2 ;;
    --hub-port)    HUB_PORT="${2:-}"; shift 2 ;;
    --https-port)  BRIDGE_HTTPS_PORT="${2:-}"; shift 2 ;;
    --ssh-port)    SSH_PORT="${2:-}"; shift 2 ;;
    --new-token)   NEW_TOKEN=1; shift ;;
    --off)         OFF_MODE=1; shift ;;
    *) fail "Unknown flag: $1" ;;
  esac
done

[[ "$(id -u)" -eq 0 ]] || fail "Run as root or with sudo."

if [[ "$OFF_MODE" -eq 1 ]]; then
  systemctl stop antigem-tailscale-pair 2>/dev/null || true
  systemctl disable --now antigem-bridge 2>/dev/null || true
  tailscale serve --https=443 --set-path /antigem-tailscale-pair off 2>/dev/null || true
  tailscale serve --https="$BRIDGE_HTTPS_PORT" --set-path /antigem-tailscale-pair off 2>/dev/null || true
  tailscale serve --https="$BRIDGE_HTTPS_PORT" off 2>/dev/null || true
  tailscale serve --https="$HUB_TCP_PORT" off 2>/dev/null || true
  tailscale serve --tcp="$HUB_TCP_PORT" off 2>/dev/null || true
  echo "AntiGem Tailscale Serve rules and services removed (:443 left untouched)."
  exit 0
fi

[[ -d /run/systemd/system ]] || fail "This setup requires a Linux server running systemd."
command -v curl >/dev/null 2>&1 || fail "curl is required."
command -v python3 >/dev/null 2>&1 || fail "python3 is required."

if [[ -z "$RUN_USER" ]]; then
  if [[ -n "${SUDO_USER:-}" && "$SUDO_USER" != "root" ]]; then
    RUN_USER="$SUDO_USER"
  else
    RUN_USER="root"
  fi
fi

RUN_HOME="$(getent passwd "$RUN_USER" | cut -d: -f6 || true)"
[[ -n "$RUN_HOME" && -d "$RUN_HOME" ]] || fail "User '$RUN_USER' not found."
RUN_UID="$(id -u "$RUN_USER")"
RUN_GID="$(id -g "$RUN_USER")"

if [[ -z "$SSH_PORT" ]]; then
  SSH_PORT="$(awk 'tolower($1)=="port"{print $2; exit}' /etc/ssh/sshd_config /etc/ssh/sshd_config.d/*.conf 2>/dev/null || true)"
  [[ "$SSH_PORT" =~ ^[0-9]+$ ]] || SSH_PORT=22
fi

# --- 1. Tailscale -------------------------------------------------------------------------------
if ! command -v tailscale >/dev/null 2>&1; then
  say "Installing Tailscale…"
  curl -fsSL https://tailscale.com/install.sh | sh
fi
systemctl enable --now tailscaled >/dev/null 2>&1 || true

ts_json() { tailscale status --json --peers=false 2>/dev/null || true; }
STATE="$(ts_json | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('BackendState',''))" 2>/dev/null || true)"
if [[ "$STATE" != "Running" ]]; then
  say "Sign this server in to Tailscale (same account you will use in AntiGem):"
  tailscale up || fail "Tailscale did not connect. Run 'sudo tailscale up' manually and retry."
  for _ in $(seq 1 15); do
    STATE="$(ts_json | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('BackendState',''))" 2>/dev/null || true)"
    [[ "$STATE" == "Running" ]] && break
    sleep 1
  done
fi
[[ "$STATE" == "Running" ]] || fail "Tailscale is not connected (state: ${STATE:-unknown})."

DNS_NAME="$(ts_json | python3 -c "import sys,json; print(json.load(sys.stdin).get('Self',{}).get('DNSName','').rstrip('.'))")"
[[ -n "$DNS_NAME" ]] || fail "No MagicDNS name found. Enable MagicDNS in the Tailscale admin console."

if tailscale funnel status 2>/dev/null | grep -qi "funnel on"; then
  fail "Tailscale Funnel is enabled on this node. Disable Funnel first so AntiGem stays tailnet-only."
fi

OWNER_LOGIN="$(ts_json | python3 -c "import sys,json; d=json.load(sys.stdin); s=d.get('Self') or {}; u=(d.get('User') or {}).get(str(s.get('UserID','')),{}); print(u.get('LoginName',''))" 2>/dev/null || true)"

# --- 2. Ensure agy_ide_bridge binary ------------------------------------------------------------
BRIDGE_DIR="$RUN_HOME/.antigem"
BRIDGE_BIN="$BRIDGE_DIR/agy_ide_bridge"
install -d -m 755 -o "$RUN_USER" -g "$RUN_GID" "$BRIDGE_DIR"

if [[ ! -x "$BRIDGE_BIN" ]]; then
  if [[ -n "$SCRIPT_DIR" && -f "$SCRIPT_DIR/../agy_ide_bridge/main.go" ]] && command -v go >/dev/null 2>&1; then
    say "Building agy_ide_bridge from local source…"
    (
      cd "$SCRIPT_DIR/../agy_ide_bridge"
      CGO_ENABLED=0 go build -ldflags="-s -w" -o "$BRIDGE_BIN" main.go
    )
    chown "$RUN_USER:$RUN_GID" "$BRIDGE_BIN"
    chmod 755 "$BRIDGE_BIN"
  elif [[ -n "${ANTIGEM_BRIDGE_URL:-}" ]]; then
    say "Downloading agy_ide_bridge from $ANTIGEM_BRIDGE_URL…"
    curl -fsSL "$ANTIGEM_BRIDGE_URL" -o "$BRIDGE_BIN"
    chown "$RUN_USER:$RUN_GID" "$BRIDGE_BIN"
    chmod 755 "$BRIDGE_BIN"
  else
    ARCH="$(uname -m)"
    fail "Missing $BRIDGE_BIN.
Build it (or copy agy_ide_bridge_linux_$( [[ "$ARCH" == "aarch64" || "$ARCH" == "arm64" ]] && echo arm64 || echo amd64 ) there with chmod +x), or re-run with ANTIGEM_BRIDGE_URL=<url>, then run this script again."
  fi
fi

# --- 3. Security token (12 lowercase alphanumeric chars, matching AuthPreferences.TOKEN_LENGTH) ----
TOKEN_DIR="$RUN_HOME/.antigem_bridge"
TOKEN_FILE="$TOKEN_DIR/csrf_token.txt"
install -d -m 700 -o "$RUN_USER" -g "$RUN_GID" "$TOKEN_DIR"

EXISTING_TOKEN=""
[[ -f "$TOKEN_FILE" ]] && EXISTING_TOKEN="$(tr -d ' \r\n' <"$TOKEN_FILE")"
if [[ "$NEW_TOKEN" -eq 1 || ! "$EXISTING_TOKEN" =~ ^[0-9a-z]{12}$ ]]; then
  python3 -c "import secrets,string; a=string.ascii_lowercase+string.digits; print(''.join(secrets.choice(a) for _ in range(12)))" >"$TOKEN_FILE"
  chown "$RUN_USER:$RUN_GID" "$TOKEN_FILE"
  chmod 600 "$TOKEN_FILE"
fi
TOKEN="$(tr -d ' \r\n' <"$TOKEN_FILE")"

# --- 4. Detect agent CLIs -----------------------------------------------------------------------
find_bin() {
  local name="$1"; shift
  local c
  for c in "$@"; do
    [[ -n "$c" && -x "$c" ]] && { echo "$c"; return 0; }
  done
  command -v "$name" 2>/dev/null || true
}
# Stop antigem-bridge before touching binaries so dedicated ~/.antigem/agy is never busy (ETXTBSY).
systemctl stop antigem-bridge 2>/dev/null || true

AGY_SRC="$(find_bin agy "$RUN_HOME/.local/bin/agy" "$RUN_HOME/.gemini/bin/agy" "$RUN_HOME/.antigravity/bin/agy" /usr/local/bin/agy /usr/bin/agy /root/.local/bin/agy)"
AGY_BIN=""
# Stage a dedicated copy of agy in $BRIDGE_DIR/agy (~/.antigem/agy) owned by $RUN_USER.
# agy_ide_bridge patches its --bin in-place (O_RDWR) with the 20-byte CSRF header; using a dedicated
# copy avoids both "permission denied" (root-owned /usr/local/bin/agy) and "text file busy" (ETXTBSY
# when another agy process such as `agy remote-control serve` is already running on the server).
if [[ -n "$AGY_SRC" ]]; then
  REAL_AGY="$(readlink -f "$AGY_SRC" 2>/dev/null || echo "$AGY_SRC")"
  if [[ -f "$REAL_AGY" ]]; then
    DEDICATED_AGY="$BRIDGE_DIR/agy"
    if [[ "$REAL_AGY" != "$DEDICATED_AGY" ]]; then
      say "Staging dedicated agy binary at $DEDICATED_AGY (avoids ETXTBSY / permission conflicts)…"
      cp -f "$REAL_AGY" "$BRIDGE_DIR/.agy.tmp"
      chown "$RUN_USER:$RUN_GID" "$BRIDGE_DIR/.agy.tmp"
      chmod 755 "$BRIDGE_DIR/.agy.tmp"
      mv -f "$BRIDGE_DIR/.agy.tmp" "$DEDICATED_AGY"
      REAL_DIR="$(dirname "$REAL_AGY")"
      if [[ -f "$REAL_DIR/agy.va39" ]]; then
        cp -f "$REAL_DIR/agy.va39" "$BRIDGE_DIR/.agy.va39.tmp"
        chown "$RUN_USER:$RUN_GID" "$BRIDGE_DIR/.agy.va39.tmp"
        chmod 755 "$BRIDGE_DIR/.agy.va39.tmp"
        mv -f "$BRIDGE_DIR/.agy.va39.tmp" "$BRIDGE_DIR/agy.va39"
      fi
    fi
    AGY_BIN="$DEDICATED_AGY"
  fi
fi
CLAUDE_BIN="$(find_bin claude "$RUN_HOME/.local/bin/claude" /usr/local/bin/claude /usr/bin/claude)"
OPENCODE_BIN="$(find_bin opencode "$RUN_HOME/.opencode/bin/opencode" "$RUN_HOME/.local/bin/opencode" /usr/local/bin/opencode)"
CODEX_BIN="$(find_bin codex "$RUN_HOME/.local/bin/codex" /usr/local/bin/codex /usr/bin/codex)"

EXEC_ARGS="$BRIDGE_BIN -f -p $BRIDGE_PORT --hub-port $HUB_PORT --bind 127.0.0.1"
[[ -n "$AGY_BIN" ]] && EXEC_ARGS="$EXEC_ARGS --bin $AGY_BIN"
[[ -n "$CLAUDE_BIN" ]] && EXEC_ARGS="$EXEC_ARGS --claude-bin $CLAUDE_BIN"
[[ -n "$OPENCODE_BIN" ]] && EXEC_ARGS="$EXEC_ARGS --opencode-bin $OPENCODE_BIN"
[[ -n "$CODEX_BIN" ]] && EXEC_ARGS="$EXEC_ARGS --codex-bin $CODEX_BIN"

# --- 5. systemd unit for agy_ide_bridge ---------------------------------------------------------
say "Starting antigem-bridge on 127.0.0.1:${BRIDGE_PORT} (hub on 127.0.0.1:${HUB_PORT})…"
cat >/etc/systemd/system/antigem-bridge.service <<EOF
[Unit]
Description=AntiGem IDE Bridge (Tailnet-only)
After=network.target tailscaled.service

[Service]
Type=simple
User=$RUN_USER
Group=$RUN_GID
WorkingDirectory=$RUN_HOME
Environment="HOME=$RUN_HOME"
Environment="PATH=$RUN_HOME/.local/bin:$RUN_HOME/.gemini/bin:$RUN_HOME/.antigravity/bin:$RUN_HOME/.opencode/bin:/usr/local/bin:/usr/bin:/bin"
ExecStart=$EXEC_ARGS
Restart=on-failure
RestartSec=3

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable antigem-bridge >/dev/null 2>&1 || true
systemctl restart antigem-bridge

HEALTH_OK=0
for _ in $(seq 1 30); do
  if curl -fsS -m 2 "http://127.0.0.1:${BRIDGE_PORT}/api/health" >/dev/null 2>&1; then
    HEALTH_OK=1
    break
  fi
  sleep 1
done
[[ "$HEALTH_OK" -eq 1 ]] || {
  journalctl -u antigem-bridge -n 30 --no-pager >&2 || true
  fail "antigem-bridge did not answer on 127.0.0.1:${BRIDGE_PORT}/api/health."
}

# --- 6. Tailscale Serve (coexists cleanly with Hermes Pocket on :443!) --------------------------
# AntiGem uses :9443 (HTTPS) for Bridge and :8443 (raw TCP) for HTTP/2 h2c AGY Hub, leaving :443 `/`
# completely free for Hermes Pocket (127.0.0.1:9120) or other services on the same server.
say "Configuring Tailscale Serve (Bridge on :${BRIDGE_HTTPS_PORT}, Hub on :${HUB_TCP_PORT}; :443 left free for Hermes)…"

# Clean up any legacy AntiGem rule that previously hijacked :443 `/` (and restore Hermes :9120 if it is running).
SERVE_JSON="$(tailscale serve status --json 2>/dev/null || echo '{}')"
if [[ "$BRIDGE_HTTPS_PORT" != "443" ]] && python3 - "$SERVE_JSON" "$BRIDGE_PORT" <<'PY'
import json, sys
d = json.loads(sys.argv[1] or "{}")
bp = sys.argv[2]
for _, w in (d.get("Web") or {}).items():
    p = ((w.get("Handlers") or {}).get("/") or {}).get("Proxy", "")
    if p in (f"http://127.0.0.1:{bp}", "http://127.0.0.1:1238", "http://127.0.0.1:1236"):
        sys.exit(0)
sys.exit(1)
PY
then
  tailscale serve --https=443 --set-path / off 2>/dev/null || tailscale serve --https=443 off 2>/dev/null || true
  if (exec 3<>"/dev/tcp/127.0.0.1/9120") 2>/dev/null; then
    say "Restoring Hermes Gateway on :443 (http://127.0.0.1:9120)…"
    tailscale serve --bg --https=443 "http://127.0.0.1:9120" 2>/dev/null || true
  fi
fi

tailscale serve --bg --https="$BRIDGE_HTTPS_PORT" "http://127.0.0.1:${BRIDGE_PORT}"
tailscale serve --https="$HUB_TCP_PORT" off 2>/dev/null || true
tailscale serve --bg --tcp="$HUB_TCP_PORT" "tcp://127.0.0.1:${HUB_PORT}"

if [[ "$BRIDGE_HTTPS_PORT" == "443" ]]; then
  BRIDGE_URL="https://${DNS_NAME}"
else
  BRIDGE_URL="https://${DNS_NAME}:${BRIDGE_HTTPS_PORT}"
fi
HUB_URL="http://${DNS_NAME}:${HUB_TCP_PORT}"

HUB_STATE="missing (install agy on server or in Settings → Antigravity → Account & CLI)"
if [[ -n "$AGY_BIN" ]]; then
  HUB_STATE="starting"
  for _ in $(seq 1 20); do
    if (exec 3<>"/dev/tcp/127.0.0.1/${HUB_PORT}") 2>/dev/null; then
      HUB_STATE="online (127.0.0.1:${HUB_PORT})"
      break
    fi
    sleep 1
  done
fi

# --- 7. One-shot 15-minute pairing door ---------------------------------------------------------
PAIR_OK=0
PAIR_SERVICE="antigem-tailscale-pair"
PAIR_PATH="/antigem-tailscale-pair"
PAIR_DIR="/run/antigem-pair"

systemctl stop "$PAIR_SERVICE" 2>/dev/null || true
if [[ -n "$OWNER_LOGIN" ]]; then
  rm -rf "$PAIR_DIR"
  mkdir -m 700 "$PAIR_DIR"
  printf '%s\n' "$OWNER_LOGIN" >"$PAIR_DIR/owner"
  python3 - "$PAIR_DIR/meta.json" "$DNS_NAME" "$BRIDGE_URL" "$HUB_URL" "$SSH_PORT" "$RUN_USER" "$TOKEN_FILE" "$BRIDGE_BIN" "$AGY_BIN" "$CLAUDE_BIN" "$OPENCODE_BIN" "$CODEX_BIN" <<'PY'
import json, sys
out = sys.argv[1]
dns, bridge_url, hub_url, ssh_port, ssh_user, token_file, bridge_bin, agy_bin, claude_bin, opencode_bin, codex_bin = sys.argv[2:]
data = {
    "serverName": dns.split(".")[0],
    "dnsName": dns,
    "bridgeUrl": bridge_url,
    "hubUrl": hub_url,
    "sshHost": dns,
    "sshPort": int(ssh_port),
    "sshUser": ssh_user,
    "tokenFile": token_file,
    "bridgeBin": bridge_bin,
    "agyBin": agy_bin,
    "claudeBin": claude_bin,
    "openCodeBin": opencode_bin,
    "codexBin": codex_bin,
}
with open(out, "w", encoding="utf-8") as f:
    json.dump(data, f)
PY
  chmod 600 "$PAIR_DIR/meta.json" "$PAIR_DIR/owner"

  if [[ -n "$SCRIPT_DIR" && -f "$SCRIPT_DIR/pair.py" ]]; then
    cp "$SCRIPT_DIR/pair.py" "$PAIR_DIR/pair.py"
  else
    curl -fsSL --max-time 60 "$ANTIGEM_SERVER_RAW/pair.py" -o "$PAIR_DIR/pair.py" || true
  fi

  if [[ -s "$PAIR_DIR/pair.py" ]]; then
    TAILSCALE_BIN="$(command -v tailscale)"
    PY_BIN="$(command -v python3)"
    cat >/etc/systemd/system/${PAIR_SERVICE}.service <<EOF
[Unit]
Description=AntiGem one-tap Tailscale pairing door
After=network.target tailscaled.service antigem-bridge.service

[Service]
ExecStart=$PY_BIN -I $PAIR_DIR/pair.py $PAIR_DIR/pair.sock $PAIR_DIR/meta.json $PAIR_DIR/owner $RUN_USER $PAIR_SECONDS
ExecStopPost=-+$TAILSCALE_BIN serve --https=443 --set-path $PAIR_PATH off
ExecStopPost=-+$TAILSCALE_BIN serve --https=$BRIDGE_HTTPS_PORT --set-path $PAIR_PATH off
RuntimeMaxSec=$((PAIR_SECONDS + 60))
NoNewPrivileges=yes
PrivateTmp=yes
RuntimeDirectory=antigem-pair
RuntimeDirectoryMode=0700
EOF
    systemctl daemon-reload
    if systemctl start "$PAIR_SERVICE"; then
      for _ in $(seq 1 20); do
        [[ -S "$PAIR_DIR/pair.sock" ]] && break
        sleep 0.5
      done
      if [[ -S "$PAIR_DIR/pair.sock" ]]; then
        "$TAILSCALE_BIN" serve --bg --https="$BRIDGE_HTTPS_PORT" --set-path "$PAIR_PATH" "unix:$PAIR_DIR/pair.sock" >/dev/null 2>&1 && PAIR_OK=1 || true
        "$TAILSCALE_BIN" serve --bg --https=443 --set-path "$PAIR_PATH" "unix:$PAIR_DIR/pair.sock" >/dev/null 2>&1 && PAIR_OK=1 || true
      fi
    fi
  fi
fi

say "Done. AntiGem stays on 127.0.0.1; only your Tailscale tailnet can reach it."
echo ""
echo "In AntiGem: Settings → Tailscale Server"
echo "  1. Tap 'Sign in to Tailscale (OAuth)' with account: ${OWNER_LOGIN:-<same tailnet account>}"
echo "  2. Tap '${DNS_NAME%%.*}' in the device list, then tap 'Connect to Server'."
if [[ "$PAIR_OK" -eq 1 ]]; then
  echo "  (One-tap pairing door is open for $((PAIR_SECONDS / 60)) minutes for one phone.)"
else
  echo "  (Pairing door could not be opened; use Manual SSH & Token Setup in the app.)"
fi
echo ""
echo "Manual fallback values:"
echo "  IDE Bridge: $BRIDGE_URL"
echo "  AGY Hub:    $HUB_URL"
echo "  SSH Host:   $DNS_NAME (port $SSH_PORT, user $RUN_USER)"
echo "  Token:      $TOKEN"
echo "  AGY Hub:    $HUB_STATE"
echo "  agy:        ${AGY_BIN:-MISSING}"
echo "  claude:     ${CLAUDE_BIN:-MISSING}"
echo "  opencode:   ${OPENCODE_BIN:-MISSING}"
echo "  codex:      ${CODEX_BIN:-MISSING}"
