#!/usr/bin/env bash
# Entry point for the reviewed local Termux action. Only the APK calls this.
set -euo pipefail
umask 077
[[ "${ANTIGEM_ACP_SETUP_UI:-}" == 1 && $# -ge 2 ]] || exit 1
exec 3>&1 >/dev/null 2>&1
phase() { printf 'ACP_SETUP %s\n' "$1" >&3; }
fail() { phase "$1"; exit 1; }
case "${PREFIX:-}" in
    /data/data/ai.antigem/files/usr|/data/user/0/ai.antigem/files/usr|\
    /data/data/ai.antidev/files/usr|/data/user/0/ai.antidev/files/usr) ;;
    *) fail wrong_host ;;
esac
[[ "$(/system/bin/getprop ro.product.cpu.abi)" == arm64-v8a ]] || fail wrong_host
[[ "$(realpath "$HOME")" == "$(realpath "$PREFIX/../home")" ]] || fail wrong_host
cd -- "$(dirname -- "$0")"
id=$1
archive=$2
shift 2
[[ "$id" =~ ^[a-z0-9-]+$ ]] || fail unknown
if [[ "$id" != tools ]]; then
    [[ -f "profiles/$id.json" && -f prepare.sh ]] || fail unknown
fi
if [[ -n "$archive" ]]; then
    [[ "$archive" == /* && ( "$id" == cursor || "$id" == devin ) && -f "$archive" ]] || fail program_missing
fi
for tool in "$@"; do
    case "$tool" in
        openssl|nodejs-lts|npm|bun|codex|opencode|ripgrep|brotli) ;;
        *) fail unknown ;;
    esac
done
if (( $# )); then
    phase environment
    pkg install -y "$@" </dev/null 3>&- || fail missing_tools
fi
if [[ "$id" != tools ]]; then
    phase package
    "$PREFIX/bin/bash" ./prepare.sh "$id" "$archive" </dev/null 3>&- || fail package_failed
fi
phase ready
