#!/usr/bin/env bash
# AntiGem's optional ARM64 Ubuntu setup. Run only after reviewing the plan.
# The local Ubuntu filesystem is shared with Android Dev and REA. Never reset
# it, change its package set or copy the user's Termux account into it.
set -euo pipefail
umask 077
# Only status codes go to the in-app review. Leave package output on stderr.
exec 3>&1 1>&2
if [[ "${ANTIGEM_ACP_SETUP_UI:-}" == 1 ]]; then exec >/dev/null 2>&1; fi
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
id=${1:-}
requested=${2:-}
[[ "$id" =~ ^[a-z0-9-]+$ ]] || fail unknown
if [[ "$id" == existing ]]; then
    [[ "$requested" =~ ^(/)?[a-zA-Z0-9_][a-zA-Z0-9./_+-]*$ && "$requested" != *..* ]] || fail unknown
    [[ "$requested" == /* || "$requested" != */* ]] || fail unknown
    kind=existing
else
    row=$(awk -F '\t' -v agent="$id" '$1 == agent {print;exit}' ubuntu.tsv)
    [[ -n "$row" ]] || fail unknown
    IFS=$'\t' read -r name version kind origin digest entry <<< "$row"
    [[ "$version" == "$requested" && "$version" =~ ^[0-9.]+$ ]] || fail unknown
    [[ "$entry" =~ ^[a-zA-Z0-9_.+-][a-zA-Z0-9./_+-]*$ && "$entry" != *..* ]] || fail unknown
fi
# proot-distro v5 owns the Ubuntu rootfs. There is no privileged chroot path.
pd="$PREFIX/bin/proot-distro"
container="$PREFIX/var/lib/proot-distro/containers/ubuntu"
legacy="$PREFIX/var/lib/proot-distro/installed-rootfs/ubuntu"
[[ ! -L "$container" && ! -L "$container/rootfs" ]] || fail conflict
if [[ -d "$legacy" && ! -d "$container" ]]; then fail legacy; fi
phase environment
if [[ ! -x "$pd" ]]; then
    pkg install -y proot-distro </dev/null || fail package_failed
fi
if [[ ! -d "$container/rootfs" ]]; then
    [[ ! -e "$container" ]] || fail conflict
    phase ubuntu
    "$pd" install --architecture aarch64 ubuntu:24.04 </dev/null || fail ubuntu_failed
fi
[[ -x "$container/rootfs/usr/bin/env" ]] || fail ubuntu_failed
opt=(login --isolated --user 1000:1000 --env HOME=/home/ubuntu)
phase checking
# A directory alone is insufficient. Some Android runtimes cannot execute
# a process under PRoot. Check before downloading the adapter or a runtime.
"$pd" "${opt[@]}" --work-dir / ubuntu -- /usr/bin/true </dev/null || fail startup_failed
if [[ "$kind" == existing ]]; then
    "$pd" "${opt[@]}" --work-dir / ubuntu -- /bin/sh -c \
        'file=$(command -v "$1") && test -f "$file" && test -x "$file"' check "$requested" </dev/null || fail program_missing
    phase ready
    exit 0
fi
root="$HOME/.antigem-acp-ubuntu"
[[ ! -L "$root" ]] || fail conflict
mkdir -p "$root"
target="$root/$id-$version"
stamp=$(printf '%s\n' "$row" | sha256sum | cut -d ' ' -f1)
if [[ -e "$target" || -L "$target" ]]; then
    [[ ! -L "$target" && -f "$target/.ready" && "$(cat "$target/.ready")" == "$stamp" && -x "$target/$entry" ]] || fail conflict
    phase ready
    exit 0
fi
stage=$(mktemp -d "$root/.prepare.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
mkdir "$stage/files" "$stage/home"
guest=/opt/antigem-acp
ca="$PREFIX/etc/tls/cert.pem"
[[ -s "$ca" ]] || fail package_failed
cp -- "$ca" "$stage/files/ca.pem"
guest_path=$guest/node/bin:$guest/app/node_modules/.bin:$guest/venv/bin:/usr/local/bin:/usr/bin:/bin
ubuntu() {
    "$pd" "${opt[@]}" --bind "$stage/files:$guest" --bind "$stage/home:/home/ubuntu" \
        --work-dir "$guest" \
        --env "PATH=$guest_path" --env "SSL_CERT_FILE=$guest/ca.pem" ubuntu -- "$@"
}
fetch() {
    [[ "$1" == https://* && "$2" =~ ^[0-9a-f]{64}$ ]] || fail unknown
    curl -q -fsSL --proto '=https' --proto-redir '=https' --connect-timeout 25 --max-time 720 \
        --max-filesize 536870912 --output "$stage/download" "$1" || fail download_failed
    printf '%s  %s\n' "$2" "$stage/download" | sha256sum -c - >/dev/null || fail integrity
}
unpack() {
    tar -xf "$stage/download" --no-same-owner --no-same-permissions -C "$1" "${@:2}" || fail package_failed
}
phase package
case "$kind" in
    tar|zip|raw|brotli)
        fetch "$origin" "$digest"
        case "$kind" in
            raw) mv "$stage/download" "$stage/files/$entry" ;;
            zip)
                if [[ ! -x "$PREFIX/bin/unzip" ]]; then pkg install -y unzip </dev/null || fail package_failed; fi
                unzip -qq "$stage/download" -d "$stage/files" || fail package_failed ;;
            brotli)
                if [[ ! -x "$PREFIX/bin/brotli" ]]; then pkg install -y brotli </dev/null || fail package_failed; fi
                unpack "$stage/files"
                brotli -d "$stage/files/$entry.br" -o "$stage/files/$entry" || fail package_failed ;;
            tar) unpack "$stage/files" ;;
        esac
        [[ -f "$stage/files/$entry" && "$(realpath "$stage/files/$entry")" == "$(realpath "$stage/files")/$entry" ]] || fail integrity
        chmod 700 "$stage/files/$entry"
        ;;
    npm)
        # The node distribution includes npm. Keep both private to this version.
        phase runtime
        fetch 'https://nodejs.org/dist/v24.24.0/node-v24.24.0-linux-arm64.tar.xz' \
            1d72b6c0f94bed300f455af7a57c373b1b899cf6768c51176b336a200db5de31
        mkdir "$stage/files/node" "$stage/files/app"
        unpack "$stage/files/node" --strip-components=1
        phase package
        ubuntu /bin/bash -s -- "$origin" "$digest" <<'NODE' || fail package_failed
set -euo pipefail
cd /opt/antigem-acp/app
printf '%s\n' '{"name":"antigem-agent","private":true}' >package.json
flags=(--ignore-scripts --no-fund --no-audit --no-update-notifier --registry=https://registry.npmjs.org/)
npm install --package-lock-only --save-exact "${flags[@]}" "$1"
node - "$1" "$2" <<'VERIFY'
const lock = require("./package-lock.json").packages
const spec = process.argv[2], split = spec.lastIndexOf("@")
const main = lock["node_modules/" + spec.slice(0, split)]
if (!main || main.version !== spec.slice(split + 1) || main.integrity !== process.argv[3]) process.exit(1)
for (const [path, p] of Object.entries(lock)) {
  if (path && (!p.resolved?.startsWith("https://registry.npmjs.org/") || !p.integrity?.startsWith("sha512-"))) process.exit(1)
}
VERIFY
npm ci "${flags[@]}"
NODE
        ;;
    python)
        phase runtime
        fetch 'https://github.com/astral-sh/uv/releases/download/0.14.0/uv-aarch64-unknown-linux-gnu.tar.gz' \
            8c02faed8eca1fba99194a9ee56c4795ff78d894bb28559cc2898257d7a88fef
        unpack "$stage/files" --strip-components=1 uv-aarch64-unknown-linux-gnu/uv
        phase package
        ubuntu /bin/bash -s -- "$origin" "$digest" <<'PYENV' || fail package_failed
set -euo pipefail
cd /opt/antigem-acp
export UV_NO_CONFIG=1 UV_PYTHON_INSTALL_DIR=/opt/antigem-acp/python
./uv venv --managed-python --python 3.12 venv
printf '%s\n' "$1" > requirements.in
./uv pip compile --only-binary :all: --generate-hashes --python venv/bin/python \
    --index-url https://pypi.org/simple requirements.in -o versions.txt
grep -Fq -- "--hash=sha256:$2" versions.txt
./uv pip install --require-hashes --only-binary :all: --python venv/bin/python \
    --index-url https://pypi.org/simple -r versions.txt
PYENV
        ;;
    *) fail unknown ;;
esac
# Check the installed entry inside the actual namespace without running it.
ubuntu /usr/bin/test -x "$guest/$entry" </dev/null || fail program_missing
printf '%s\n' "$stamp" >"$stage/files/.ready"
[[ ! -e "$target" && ! -L "$target" ]] || fail conflict
mv -T -- "$stage/files" "$target"
phase ready
