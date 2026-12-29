# ACP21–23 on physical Android

**29 December 2026 · Engineering run on one ARM64 phone** · [Ledger](../PROGRESS.md#physical-android) · [Acceptance](../ACCEPTANCE.md) · [Repair routes](../REPAIR_TESTS.md) · [Release decision](../release/README.md)

## Scope and controls

The owner authorized an ADB install and physical checks. The phone reported OnePlus CPH2487, Android 16 (API 36), ARM64, 4 KiB pages and 7,399,716 KiB of RAM. The initial screen configuration was 1240 × 2772, 476 dpi, 417 × 932 dp, 120 Hz reported, en-IN, dark mode, 0.9 font scale and 0.5 animation scales. It was unplugged. ADB ran over the LAN. Do not pool these results with desktop tests or an optimized Android release.

Use the same debug signing identity, label and otherwise unused application ID for the two builds. Preserve existing installs. Use only test-owned prompts, projects and approvals. Keep backups and temporary credentials private. Exclude raw UI dumps, device addresses, account details, paths, tokens and chat contents from the results.

| Build | Source | Version | Purpose |
| --- | --- | --- | --- |
| Pre-ACP | `a4a3b1e0` | 3.0.0-beta.8 (179) | Seed and close the old install, preserve a separate backup |
| ACP | `380aa814` | 3.0.0-beta.9 (180) | Upgrade, inspect recovery and exercise the packaged Android bridge |

Build each checkout with its pinned submodules on Intel macOS, JDK 21, Gradle 9.6.1 and Go 1.27.5. Debug uses the normal ARM64 settings, includes the Linux bridge and skips R8. Bundling a chroot binary does not establish that a chroot was run.

```sh
./gradlew :app:assembleDebug -PappId=ai.acptest '-PappName=AntiGem ACP' --offline --max-workers=1
```

## Evidence boundaries

- **ACP21.3** covers the actual Android UI, local history, recovery instructions, diagnostic preview and Back behavior. Android UI automation can inspect roles and visible strings. Human task completion and spoken TalkBack output require separate observations.
- **ACP22** separates Android launch and rendering, local host behavior, the built-in example and each independent model-free SDK. Record each dialect separately. The SDKs are the pinned Ironpark v0.10.0 dual-agent and Coder v0.20.0 example, built with `GOOS=android GOARCH=arm64 CGO_ENABLED=0` and the [existing commands](../../../scripts/acp/README.md#sdk-comparison). No live registry route is credited.
- **ACP23.2** distinguishes replacing an APK, restoring a closed copy, restarting a bridge and changing a provider package. Every downgrade uses the matching older data in a fresh test sandbox. Do not run an old binary against the only newer data.

## Installed baseline

Verified the debug signature with `apksigner`, checked the manifest with `aapt`, installed with `adb install --no-incremental` and compared SHA-256 with the file returned by `pm path`. Code 179 matched. The initial cold launch into setup took 3,101 ms as reported by `am start -W`. Exclude this first run from the steady launch comparison.

Declined optional analytics, enabled required notifications and left file, microphone and unrestricted battery access off. Skipped Linux setup and chose only On-device. The app recorded the safety check as skipped. The device briefly switched away during setup. On return the new chat showed On-device, no model and the expected offline message. No model was downloaded and no prompt was sent.

**Native draft control.** Typed an unsent marker in the new On-device composer and dismissed the keyboard. The marker was visible with Send enabled. After `am force-stop`, a cold launch and a warm return, the composer was empty on code 179. The pre-ACP view model keeps native drafts in a process-local map. This limits what a package replacement can preserve. Test ACP's disk-backed draft independently.

**Old data.** After the launch samples, stopped only the test package and used `run-as` to archive its files, no-backup directory, preferences and databases in a private temporary directory. All 41 regular files matched a second closed read by relative name and SHA-256. Excluded caches and Android system state, including permission grants and Keystore entries.

## Installed upgrade and package size

**ACP23.2, A10, A11.** Confirmed both debug signer certificates matched. The original code 179 data still matched the backup immediately before `adb install --no-incremental -r` of code 180. The installed hash, UID, original install time and version identified a real package update. Before opening 180, all 41 files still matched with no additions or removals. The first launch after update took 2,747 ms. It reached the offline On-device composer without repeating onboarding. Notifications remained allowed, and storage and microphone remained denied.

| Artifact | 179 | 180 |
| --- | ---: | ---: |
| APK bytes | 90,665,775 | 93,598,530 |
| DEX files | 32 | 33 |
| Compressed DEX bytes | 62,437,393 | 64,340,542 |
| DEX method references summed across files | 585,836 | 604,828 |
| Android bridge raw / xz bytes | 23,986,470 / 6,585,572 | 25,821,478 / 7,052,472 |
| Linux bridge raw / xz bytes | 21,692,576 / 6,291,752 | 23,396,512 / 6,778,856 |

The debug APK grew by 2,932,755 bytes. Six native libraries had the same aggregate sizes per ABI. The candidate APK contained four ACP resources and the recovery guide topic. The reference preceded other beta.9 changes too. This comparison cannot isolate ACP's contribution.

| SHA-256 | Verified digest |
| --- | --- |
| 179 APK | `5dff4c58c8208f1eb8769534ec57b5b467c9c5ad8803c6258b09534b8c5aa1a3` |
| 180 APK | `cba47b02d3e80973038f49eed83accafd5def1a81f5f3cb47c80aa7b03c8f741` |
| 180 Android bridge, decompressed | `fb2abbe0f8902d80dbf24bc0444150089de35328557cdca6f070cc2caa59c62a` |

## A1 · Launch and idle samples

Use `am force-stop` and `am start -W` with the launcher intent for each cold start, wait five seconds, then sample the main PID with `dumpsys meminfo`, `gfxinfo` and procfs. Send Home, wait 1.5 seconds, then relaunch and require the same PID. Times are Android's TotalTime in milliseconds. The return is labelled HOT by Android. No model or independent bridge runs during this measurement.

| Build | Cold launches | Median | Hot returns | Median | Median PSS / RSS (KiB) |
| --- | --- | ---: | --- | ---: | ---: |
| 179 | 3201, 2273, 2370, 2272, 2292 | 2292 | 131, 93, 96, 92, 95 | 95 | 300783 / 475004 |
| 180 | 2589, 2732, 2291, 2447, 2456 | 2456 | 119, 117, 116, 109, 121 | 117 | 298821 / 478772 |

The first block on 180 was slower by 164 ms cold and 22 ms hot at the median. The ranges overlap. Median PSS fell 1,962 KiB and RSS rose 3,768 KiB. The five samples were taken in build order during other host activity. Keep the first observations and repeat in reverse order before interpreting a regression.

The cold snapshots had median Java heap PSS of 31,884 and 32,040 KiB, native heap PSS of 26,128 and 26,096 KiB, 88 and 87 threads, and 299 open descriptors each. The two blocks reported 307 janky frames of 2,297 and 338 of 2,353 respectively. The median of the five per-launch 95th percentiles was 19 ms for each build. These debug counters include launch and background animation. They do not time a rendered agent reply.

## ACP22 · Android bridge and independent peers

Extracted `assets/bin/agy_ide_bridge.xz` from the verified code 180 APK and compared the unpacked digest again inside the test app's private data. Ran it through `adb shell run-as ai.acptest` with a fresh home per test, loopback binding, hub and native adapters off. Used a temporary local ADB forward for the Mac driver and removed it on exit. Android ran the bridge, children and their storage. ADB and host scheduling affect wall times.

- [Lifecycle check](../../../scripts/acp/smoke.py) passed on **v1 and v2 Preview**. Each required authentication, a fresh review and an explicit trust decision. Reattach invalidated the previous lease. Allow once, reject once and cancellation produced the expected text, tool outcomes and receipts. Repeated nonces and stopped viewers were refused. At all ten active samples there was one direct worker, with none after either stop.
- [Interoperability checks](../../../scripts/acp/interop.py) used the same assertions with Android program and project paths. Ironpark v1 and v2 each returned two matching echo replies. V1 lacked session listing as expected. V2 listed the session and reported exactly one insertion per turn. Coder v1 listed the session and handled two edit rejections with three reply chunks each. Both listing-capable cases rejected the missing nonce. Each project stayed empty and the stopped viewer was refused. No model, subscription or provider trial.

## ACP23 · Interrupted operation and holds

Applied the [restart sequence](../../../scripts/acp/rollback.py) to the APK's Android bridge using one isolated test home across restarts. Stopped the process with a v1 approval pending. After restart with preview disabled, the old viewer and its approval were rejected. A new generation had no replayed decision. The original receipt was unconfirmed and the same nonce could not submit the turn again. A new v1 lifecycle passed. With an all-operation hold, inspection worked and both dialects refused launch review. Removing the hold preserved the uncertain receipt and allowed a fresh v2 lifecycle. These were operator-controlled restarts of the Android executable, independent of app updates.
