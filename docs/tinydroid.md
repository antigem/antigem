# Test AntiGem in TinyDroid

Use this guide for explicitly requested TinyDroid testing on Linux. Follow the [repository permissions](../AGENTS.md) for launches, installs and tests. TinyDroid results are separate from the [real-device checks for a PR](../CONTRIBUTING.md).

## Install the Android app

1. Reuse the running TinyDroid instance if available. To start [TinyDroid](https://github.com/zhinea/tinydroid/releases) on the PC with network access for package downloads, run `tinydroid --serve 8080 --net --no-stats --no-adb`.
2. Open [the local browser UI](http://localhost:8080/). Use the requested ARM64 APK. For a [published AntiGem release](https://github.com/antigem/antigem/releases), choose the plain `AntiGem-v<version>.apk`. TinyDroid reports `arm64-v8a` even on an x86-64 PC.
3. Drop the APK onto the page or use **Open APK**. If the requested version is already installed, open it directly.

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

## Check the requested installation

For a Codex installation and startup test, run the following in the same local environment. Skip these commands for UI-only testing.

```sh
pkg install openssl codex
codex --version
```

Confirm that the version prints and AntiGem recognizes Codex. On a fresh account the chat should show **Sign in to Codex**. This checks startup only.

## Undo the workarounds

Only reverse changes made by this setup. Inside the same local terminal, restore the original Dash link with `ln -sfn dash "$PREFIX/bin/sh"` and remove the added cache override with `rm "$PREFIX/etc/apt/apt.conf.d/98tinydroid-archives"`. Installed packages remain in place.
