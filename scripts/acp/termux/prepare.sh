#!/usr/bin/env bash
# Prepare one pinned adapter in AntiGem's private Termux home. Nothing is started.
set -euo pipefail
umask 077
fail() { printf '%s\n' "$*" >&2; exit 1; }
case "${PREFIX:-}" in
    /data/data/ai.antigem/files/usr|/data/user/0/ai.antigem/files/usr|\
    /data/data/ai.antidev/files/usr|/data/user/0/ai.antidev/files/usr) ;;
    *) fail "Open AntiGem’s local Termux terminal first." ;;
esac
[[ "$(/system/bin/getprop ro.product.cpu.abi)" == arm64-v8a ]] || fail "This setup needs ARM64 Android."
[[ "$(realpath "$HOME")" == "$(realpath "$PREFIX/../home")" ]] || fail "Unexpected Termux home."
archive=
if [[ -n "${2:-}" ]]; then
    [[ -f "$2" ]] || fail "Expected a local archive."
    archive=$(realpath "$2")
fi
cd -- "$(dirname -- "$0")"
dir=$PWD
id=${1:-}
if [[ -z "$id" ]]; then
    echo "Usage: bash prepare.sh AGENT [local-archive]"
    cut -f1 packages.tsv
    exit 0
fi
[[ "$id" =~ ^[a-z0-9-]+$ ]] || fail "Choose an agent listed in packages.tsv."
line=$(awk -F '\t' -v id="$id" '$1 == id { print; exit }' packages.tsv)
[[ -n "$line" ]] || fail "No package for this ID. Check README.md."
IFS=$'\t' read -r name version runner format exe digest url <<< "$line"
[[ "$version" =~ ^[0-9.]+$ && "$digest" =~ ^[a-f0-9]{64}$ && "$exe" != /* && "$exe" != *..* ]] || fail "Invalid package record."
[[ -f "profiles/$name.json" ]] || fail "Missing profile."
case "$runner" in
    node) [[ -x "$PREFIX/bin/node" ]] || fail "In the local terminal run: pkg install nodejs-lts" ;;
    bun) [[ -x "$PREFIX/bin/bun" ]] || fail "In the local terminal run: pkg install bun" ;;
    glibc|extra) [[ -x "$PREFIX/glibc/lib/ld-linux-aarch64.so.1" ]] || fail "Set up Linux in AntiGem first." ;;
    direct) ;;
    *) fail "Unsupported runtime." ;;
esac
if [[ "$id" == codex-acp && ! -x "$PREFIX/bin/codex" ]]; then
    fail "In the local terminal run: pkg install openssl codex"
fi
if [[ "$id" == grok-build && ! -x "$PREFIX/bin/brotli" ]]; then
    fail "In the local terminal run: pkg install brotli"
fi
if [[ "$id" == dirac || "$id" == nova || "$id" == command-code ]]; then
    [[ -x "$PREFIX/bin/npm" && -x "$PREFIX/bin/node" ]] || fail "In the local terminal run: pkg install nodejs-lts npm"
    [[ -f "locks/$id.json" ]] || fail "Missing dependency lock."
fi
if [[ "$id" == dirac && ! -x "$PREFIX/bin/rg" ]]; then
    fail "In the local terminal run: pkg install ripgrep"
fi
root="$HOME/.antigem-acp-termux"
[[ ! -L "$root" ]] || fail "The package folder is a link."
mkdir -p "$root"
target="$root/$name-$version"
[[ ! -e "$target" && ! -L "$target" ]] || fail "This version already has a folder. No files changed."
stage=$(mktemp -d "$root/.stage.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
fetch() {
    local uri=$1 expected=$2 path=$3
    printf 'Downloading %s\n' "$uri"
    curl -q --fail --location --proto '=https' --proto-redir '=https' --max-filesize 536870912 \
        --connect-timeout 20 --max-time 600 --output "$path" "$uri"
    printf '%s  %s\n' "$expected" "$path" | sha256sum -c -
}
if [[ "$format" == lock ]]; then
    [[ -z "$archive" && "$id" == command-code ]] || fail "This setup uses the bundled dependency lock."
    cp -- "$dir/locks/$id.json" "$stage/payload"
    printf '%s  %s\n' "$digest" "$stage/payload" | sha256sum -c -
elif [[ -n "$archive" ]]; then
    cp -- "$archive" "$stage/payload"
    printf '%s  %s\n' "$digest" "$stage/payload" | sha256sum -c -
elif [[ "$url" == local ]]; then
    fail "Supply your trusted $name release archive as the second argument. See README.md."
else
    fetch "$url" "$digest" "$stage/payload"
fi
# The three Debian archives are data only. Never run package scripts or replace
# the application's glibc. Copy only named libraries from the signed index pins.
if [[ "$runner" == extra && ! -d "$root/lib-1" ]]; then
    lib="$stage/lib-1"
    mkdir "$lib"
    repo=https://packages-cf.termux.dev/apt/termux-glibc/pool/stable
    fetch "$repo/g/gcc-libs-glibc/gcc-libs-glibc_14.2.1-1_aarch64.deb" \
        919c2e80a629d674dd450b0a0edd11378284f1ed9d2a8fd3c9c91d7ac72f041f "$stage/gcc.deb"
    fetch "$repo/g/glibc/glibc_2.44_aarch64.deb" \
        5392d254e84c436e96783bcb6ffffe429d6b24c7ad00490f23f06f66c4769fb6 "$stage/glibc.deb"
    fetch "$repo/z/zlib-glibc/zlib-glibc_1.3.2_aarch64.deb" \
        825d36673420387a31683deb93529bd8cb8fbd6328f061a9a26f779e016aef17 "$stage/z.deb"
    member=./data/data/com.termux/files/usr/glibc/lib
    dpkg-deb --fsys-tarfile "$stage/gcc.deb" | tar -xf - -C "$lib" --no-same-owner --strip-components=8 \
        "$member/libgcc_s.so.1" "$member/libstdc++.so.6.0.34"
    dpkg-deb --fsys-tarfile "$stage/glibc.deb" | tar -xf - -C "$lib" --no-same-owner --strip-components=8 "$member/libutil.so.1"
    dpkg-deb --fsys-tarfile "$stage/z.deb" | tar -xf - -C "$lib" --no-same-owner --strip-components=8 "$member/libz.so.1.3.2"
    ln -s libstdc++.so.6.0.34 "$lib/libstdc++.so.6"
    ln -s libz.so.1.3.2 "$lib/libz.so.1"
    mv -T -- "$lib" "$root/lib-1"
fi
if [[ "$runner" == extra ]]; then
    [[ ! -L "$root/lib-1" && -d "$root/lib-1" ]] || fail "Unexpected library folder."
    (cd "$root/lib-1"; sha256sum -c "$dir/libraries.sha256")
fi
mkdir "$stage/files"
case "$format" in
    lock) ;;
    raw) cp "$stage/payload" "$stage/files/$exe" ;;
    tar)
        options=()
        if [[ "$id" == harn ]]; then options+=(--exclude=harn-lsp --exclude=harn-dap); fi
        tar --no-same-owner --no-same-permissions "${options[@]}" -xf "$stage/payload" -C "$stage/files" ;;
    *) fail "Unknown archive type." ;;
esac
file="$stage/files/$exe"
if [[ "$id" == dirac || "$id" == nova || "$id" == command-code ]]; then
    # These JS releases need additional dependencies. The package launcher
    # and third-party setup hooks are never executed.
    if [[ "$format" == lock ]]; then
        cp "$stage/payload" "$stage/files/package-lock.json"
    else
        cp "$dir/locks/$id.json" "$stage/files/package-lock.json"
    fi
    (
        cd "$stage/files"
        "$PREFIX/bin/node" -p 'JSON.stringify(require("./package-lock.json").packages[""])' > manifest.tmp
        mv manifest.tmp package.json
        "$PREFIX/bin/npm" ci --ignore-scripts --no-bin-links --omit=optional --no-fund --no-audit --no-update-notifier \
            --prefix "$PWD" --registry=https://registry.npmjs.org/
    )
fi
if [[ "$id" == dirac ]]; then
    # Use the platform's rg and sharp's WASM fallback.
    (
        cd "$stage/files"
        mkdir -p node_modules/@vscode/ripgrep-android-arm64/bin node_modules/@img/sharp-wasm32
        ln -s "$PREFIX/bin/rg" node_modules/@vscode/ripgrep-android-arm64/bin/rg
        fetch 'https://registry.npmjs.org/@img/sharp-wasm32/-/sharp-wasm32-0.34.5.tgz' \
            cecbe6388d6aaabf67d5662b40d4995b76211fe5b7bd8fbdd3cb96f0520f319c "$stage/sharp.tgz"
        tar --no-same-owner --no-same-permissions -xf "$stage/sharp.tgz" --strip-components=1 \
            -C node_modules/@img/sharp-wasm32
    )
fi
if [[ "$id" == grok-build ]]; then
    "$PREFIX/bin/brotli" -d "$file.br" -o "$file"
fi
[[ -f "$file" && "$(realpath "$file")" == "$(realpath "$stage/files")/$exe" ]] || fail "The expected executable is missing or linked."
chmod 700 "$file"
if [[ "$id" == docker-agent ]]; then
    # No remote provider, real key, tool grants or Docker engine required for the initial check.
    cat > "$stage/files/agent.yaml" <<'YAML'
models:
  loopback:
    provider: ollama
    model: local-fixture
    base_url: http://127.0.0.1:39181
agents:
  root:
    model: loopback
    description: Local startup test
    instruction: Only reply if requested.
YAML
fi
if [[ "$id" == qoder ]]; then
    # A plain pipe on each side lets the CLI talk stdio without its platform
    # launcher. No data is stored or evaluated by this adapter.
    {
        printf '#!%s/bin/bash\n' "$PREFIX"
        cat <<'WRAPPER'
set -eo pipefail
"$PREFIX/bin/cat" | "$PREFIX/bin/bun" --no-install --no-env-file "${0%/*}/package/bundle/qodercli.js" "$@" | "$PREFIX/bin/cat"
WRAPPER
    } > "$stage/files/qoder-acp"
    chmod 700 "$stage/files/qoder-acp"
fi
mv -T -- "$stage/files" "$target"
echo "Prepared $name $version. Return to Settings → Agents → ACP and choose Use prepared agent, or import profiles/$name.json in Profiles."
