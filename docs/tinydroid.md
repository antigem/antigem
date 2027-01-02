# Test AntiGem in TinyDroid

Use this guide for explicitly requested TinyDroid testing on Linux. Follow the [repository permissions](../AGENTS.md) for launches, installs and tests. TinyDroid results are separate from the [real-device checks for a PR](../CONTRIBUTING.md).

## Install the Android app

1. Reuse the running TinyDroid instance if available. To start [TinyDroid](https://github.com/zhinea/tinydroid/releases) on the PC with network access for package downloads, run `tinydroid --serve 8080 --net --no-stats --no-adb`.
2. Open [the local browser UI](http://localhost:8080/). Use the requested ARM64 APK. For a [published AntiGem release](https://github.com/antigem/antigem/releases), choose the plain `AntiGem-v<version>.apk`. TinyDroid reports `arm64-v8a` even on an x86-64 PC.
3. Drop the APK onto the page or use **Open APK**. If the requested version is already installed, open it directly.

### ADB on the existing guest

When the owner requests ADB, use the local TinyDroid endpoint. The run with TinyDroid 0.11.5 used `--adb 5555` in place of `--no-adb` and retained the existing guest. Keep ADB on loopback. Always target that serial explicitly, even when no phone appears connected.

```sh
td=127.0.0.1:5555
adb connect "$td"
adb -s "$td" shell getprop ro.product.device
adb -s "$td" shell getprop ro.product.cpu.abi
```

Check for `tinydroid` and `arm64-v8a` before using the guest. On a requested debug update, use `adb -s "$td" install --no-incremental -r "$apk"` to retain the existing debug data. The streamed installer sometimes returned a blank error after replacing the APK. Compare the installed file with the requested APK before retrying or considering removal. For the development package in this guest, `adb -s "$td" shell pm path ai.antidev` reported `/data/app/ai.antidev.apk`. Compare `adb -s "$td" exec-out cat /data/app/ai.antidev.apk | sha256sum` with `sha256sum "$apk"`, then open the app and check the requested feature. An update timestamp alone is insufficient.

## Prepare the local terminal

Use **only AntiGem's local Termux terminal inside TinyDroid**. Leave physical phones, the PC shell, chroots and SSH sessions alone. After the local environment is extracted, apply the setup below before installing agents. If onboarding has already stopped on a package error, select **Show terminal** and wait for the shell prompt.

We reproduced two problems on TinyDroid 0.11.5 for Linux with AntiGem 3.0.0-beta.11.

- Dash returned 126 even for `exec "$PREFIX/bin/true"`. AntiGem's `relocate-debs --apt` and `dpkg` wrappers use `exec`, so APT stopped with status 100. Bash returned the correct exit codes. Changing the local `sh` link leaves the interactive shell unchanged.
- A large download could disappear when APT renamed it out of `archives/partial/`. Keeping archives under the app's files directory avoids TinyDroid's RAM cache. Preserve the `/cache/apt/archives/` suffix so [AntiGem's relocation hook](../app/src/main/java/ai/antigem/data/local/TermuxRelocation.kt) still recognizes the packages.

For a fresh or reset environment, paste this block into the local terminal. It checks the device and app first, changes only a link pointing to `dash` and leaves an existing cache override intact.

```sh
(
    set -e
    if [ "$(/system/bin/getprop ro.product.device)" != tinydroid ]; then
        echo "Expected TinyDroid"
        exit 1
    fi
    case "${PREFIX:-}" in
        /data/data/ai.antigem/files/usr|/data/user/0/ai.antigem/files/usr|\
        /data/data/ai.antidev/files/usr|/data/user/0/ai.antidev/files/usr) ;;
        *) echo "Expected AntiGem's local Termux terminal"; exit 1 ;;
    esac
    if [ "$(readlink "$PREFIX/bin/sh")" = dash ] && [ -x "$PREFIX/bin/bash" ]; then
        ln -sfn bash "$PREFIX/bin/sh"
    fi
    archives="$PREFIX/var/cache/apt/archives"
    config="$PREFIX/etc/apt/apt.conf.d/98tinydroid-archives"
    mkdir -p "$archives/partial"
    if [ ! -e "$config" ] && [ ! -L "$config" ]; then
        printf 'Dir::Cache::archives "%s/";\n' "$archives" > "$config"
    fi
)
```

Keep AntiGem's generated `99antigem-relocate` hook and `dpkg` wrapper enabled. If setup had failed, return to the installer and tap **Retry**. A bootstrap reset or Dash upgrade can restore the original shell link.

## npm in a TinyDroid ACP test

On TinyDroid with Node.js 24.24.0 and npm 12.2.3, even `npm --version` could abort with a `PoisonError` in `host/src/unix/fs.rs`. Setting the Node process title alone reproduced the crash. If this happens, run the following in AntiGem’s **local Termux terminal inside TinyDroid**. This keeps backups and comments out the two process title assignments in the installed npm scripts. Use this only in the disposable test environment. Process titles can include command arguments, so keep credentials out of them.

```sh
(
    set -e
    [ "$(/system/bin/getprop ro.product.device)" = tinydroid ] || exit 1
    case "$PREFIX" in
        /data/data/ai.antidev/files/usr|/data/user/0/ai.antidev/files/usr|/data/data/ai.antigem/files/usr|/data/user/0/ai.antigem/files/usr) ;;
        *) exit 1 ;;
    esac
    cd "$PREFIX/lib/node_modules/npm/lib"
    for file in cli/entry.js npm.js; do
        if grep -q '^[[:space:]]*process\.title = ' "$file"; then
            cp -p "$file" "$file.before-tinydroid"
            sed -i 's/^\([[:space:]]*\)process\.title = /\1\/\/ TinyDroid: process.title = /' "$file"
        fi
    done
    npm --version
)
```

After the workaround, retry the same download in **Settings → Agents → ACP**. To revert before upgrading npm, restore the original files in the same local terminal.

```sh
(
    set -e
    [ "$(/system/bin/getprop ro.product.device)" = tinydroid ] || exit 1
    cd "$PREFIX/lib/node_modules/npm/lib"
    for file in cli/entry.js npm.js; do
        if [ -f "$file.before-tinydroid" ] && grep -q '// TinyDroid: process.title' "$file"; then
            mv "$file.before-tinydroid" "$file"
        fi
    done
)
```

## Ubuntu through PRoot

In the local ARM64 guest, the Termux packages proot 5.1.107.107 and proot-distro 5.12.0 installed. The first Ubuntu 24.04 install stopped during Android group registration. In this guest, Python’s `os.getgroups()` raises `ENOSYS`. For the disposable setup check only, the installer process treated the unavailable supplementary group list as empty. It retained the primary Android group. No Python installation files were changed. Keep this workaround out of app releases.

After installation the rootfs identified itself as Ubuntu 24.04.5 LTS. TinyDroid could assemble the launch command, but both `proot-distro login --isolated ubuntu -- /usr/bin/true` and direct PRoot execution of Ubuntu’s `/usr/bin/true` failed with a missing executable even though the file and loader were present. A minimal login failed too. The [TinyDroid 0.11.5 ARM64 dispatcher](https://github.com/zhinea/tinydroid/blob/v0.11.5/core/src/a64/proc.rs#L1504) returns zero for [Linux syscall 117, ptrace](https://github.com/torvalds/linux/blob/master/include/uapi/asm-generic/unistd.h). [PRoot needs that process tracing](https://proot-me.github.io/) to translate paths. Installing the image does not prove that PRoot works. Verify execution independently before installing agents or advertising a working PRoot session. Do not reset a shared Ubuntu installation to diagnose this.

## Check the requested installation

For a Codex installation and startup test, run the following in the same local environment. Skip these commands for UI-only testing.

```sh
pkg install openssl codex
codex --version
```

Confirm that the version prints and AntiGem recognizes Codex. On a fresh account the chat should show **Sign in to Codex**. This checks startup only.

## Undo the workarounds

Only reverse changes made by this setup. Inside the same local terminal, restore the original Dash link with `ln -sfn dash "$PREFIX/bin/sh"` and remove the added cache override with `rm "$PREFIX/etc/apt/apt.conf.d/98tinydroid-archives"`. Installed packages remain in place.
