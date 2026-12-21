#!/usr/bin/env bash
# Configures Tailscale Serve (tailnet-only HTTPS) for AntiGem Server mode.
# Keeps agy_ide_bridge and agy --hub strictly on 127.0.0.1 with no public ports.
#
# Defaults match AntiGem debug builds (1238/1239). For release builds pass:
#   bash server/setup-tailscale.sh --bridge-port 1236 --hub-port 1237
set -euo pipefail

BRIDGE_PORT=1238
HUB_PORT=1239
BRIDGE_HTTPS_PORT=9443
HUB_HTTPS_PORT=8443

while [[ $# -gt 0 ]]; do
  case "$1" in
    --bridge-port) BRIDGE_PORT="$2"; shift 2 ;;
    --hub-port)    HUB_PORT="$2"; shift 2 ;;
    --bridge-https) BRIDGE_HTTPS_PORT="$2"; shift 2 ;;
    --hub-https)    HUB_HTTPS_PORT="$2"; shift 2 ;;
    --off)
      sudo tailscale serve --https="$BRIDGE_HTTPS_PORT" off || true
      sudo tailscale serve --https="$HUB_HTTPS_PORT" off || true
      sudo tailscale serve --tcp="$HUB_HTTPS_PORT" off || true
      echo "Tailscale Serve rules removed."
      exit 0
      ;;
    *) echo "Unknown flag: $1" >&2; exit 1 ;;
  esac
done

command -v tailscale >/dev/null 2>&1 || {
  echo "Tailscale is not installed. Install it first: https://tailscale.com/download/linux" >&2
  exit 1
}

DNS="$(tailscale status --json 2>/dev/null | python3 -c "import sys,json; print(json.load(sys.stdin).get('Self',{}).get('DNSName','').rstrip('.'))")"
[[ -n "$DNS" ]] || {
  echo "Tailscale is not connected or has no MagicDNS name. Run: sudo tailscale up" >&2
  exit 1
}

if tailscale funnel status 2>/dev/null | grep -qi "funnel on"; then
  echo "ERROR: Tailscale Funnel is enabled on this node. Disable Funnel first so bridge/hub stay tailnet-only." >&2
  exit 1
fi

sudo tailscale serve --bg --https="$BRIDGE_HTTPS_PORT" "http://127.0.0.1:${BRIDGE_PORT}"
sudo tailscale serve --https="$HUB_HTTPS_PORT" off 2>/dev/null || true
sudo tailscale serve --bg --tcp="$HUB_HTTPS_PORT" "tcp://127.0.0.1:${HUB_PORT}"

echo ""
echo "=== Tailscale Serve configured (tailnet-only) ==="
sudo tailscale serve status || true
echo ""
echo "=== Enter in AntiGem (Settings > Servers > Server) ==="
if [[ "$BRIDGE_HTTPS_PORT" == "443" ]]; then
  echo "  IDE Bridge: https://${DNS}"
else
  echo "  IDE Bridge: https://${DNS}:${BRIDGE_HTTPS_PORT}"
fi
echo "  AGY Hub:    http://${DNS}:${HUB_HTTPS_PORT}"
echo "  SSH Host:   ${DNS}"
echo "  SSH User:   $(id -un)"
echo ""
echo "=== Local binary check (nothing modified) ==="
[[ -x "$HOME/.antigem/agy_ide_bridge" ]] && echo "  bridge: $HOME/.antigem/agy_ide_bridge (OK)" || echo "  bridge: $HOME/.antigem/agy_ide_bridge (MISSING)"
command -v agy >/dev/null 2>&1 && echo "  agy:    $(command -v agy) (OK)" || echo "  agy:    MISSING"
command -v claude >/dev/null 2>&1 && echo "  claude: $(command -v claude) (OK)" || echo "  claude: MISSING"
