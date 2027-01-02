# ACP agents in ARM64 Termux

1–2 January 2027 · [Android setup](TINYDROID.md) · [TinyDroid package fixes](../../tinydroid.md) · [Qualification](README.md)

## What the checks cover

The baseline is the 46 entries in the app’s pinned 28 December registry. The separate manual directory contains links, overlapping products and no common executable contract. A registry ID is a test case. Two IDs can refer to the same product. The survey uses the catalog as a reproducible list, with common agents checked first.

One agent at a time on the Android ARM64 TinyDroid guest, inside AntiGem’s local Termux installation. The driver used the bundled bridge over a temporary loopback ADB forward, a separate bridge home and empty synthetic projects. No provider credentials, external sign-in, purchases or live model calls. OpenCode and Qwen Code received synthetic text prompts only after the selected model was confirmed as a local fixture. No desktop agent substituted for an Android process. TinyDroid-specific shell, APT and npm changes are recorded in the setup guide.

### Reading a result

- **Session** means the Android bridge received a session ID. **Account review** means ACP initialization completed and the bridge offered the agent’s account step. Neither proves paid inference, provider tools or a successful account connection.
- **Partial** means startup could not be reproduced reliably, the bridge did not finish initialization, or an explicit login was needed before session creation. **Blocked** identifies the first unresolved issue for the tested version and route. An unavailable package, missing prerequisite or TinyDroid failure is not a verdict on all Android devices.
- A **managed** run exercised the bridge’s installation operations. A **profile** run used an isolated installation and the bridge’s normal preflight, launch review and session start. The two are tracked separately. For native archives, compare the published digest before running anything. Use the bundled ARM64 loader only for a matching tested archive. For npm fallback trials, verify a locked source and use a private prefix with scripts and generated bin links disabled.
- Changes to a package, platform, launch arguments, integrity metadata or account require a new review. Never promote an untested version based on its display name.

### Test conditions and limits

- TinyDroid reported Android API 30 and ARM64. The app used the Termux bootstrap with Node.js 24.24.0, npm 12.2.3, Codex CLI 0.180.0, Bun 1.5.0, Python 3.14.11 and uv 0.14.0. The baseline and the ARM64 rebuild both used AntiGem debug 3.0.0-beta.11, code 182. The baseline used the existing-program route. Managed installation was checked separately against the rebuilt Android bridge.
- Each run used a fresh prompt-free launch review. The driver stopped the test session after recording the outcome. For a template with an unknown account and no configured identity, the driver also requested a new session where the client allowed it. A refusal here can be a sign-in requirement, missing setup or a runtime failure. One Kimchi attempt returned a stale stop response after the session failed.
- **OpenCode** used the signed Termux package. Its [desktop distribution launches a standalone server](https://github.com/anomalyco/opencode/blob/v2.6.7/packages/cli/src/services/standalone.ts). The Linux archive could not relaunch itself reliably via the Android loader. The Termux package negotiated v1. For the local turn, the only offered model was a loopback AntiGem Mock fixture. A temporary text-only relay dropped tool catalog and reasoning options the mock rejected. The main stream returned the expected text and end_turn. Unmatched background requests returned errors. No provider login, real model or tool execution was tested.
- **Qwen Code** used a private [OpenAI-compatible setup](https://qwenlm.github.io/qwen-code-docs/en/users/configuration/auth/) with a synthetic key and a loopback endpoint. The agent returned the local model ID with its provider suffix. Using this actual selection instead of imposing a conflicting model default let the prompt proceed. The relay extracted only the synthetic marker from the CLI’s longer input and asked AntiGem Mock for a text reply. The bridge received the expected text and `end_turn`. Other requests were refused. The result covers the text path only.
- The extra local model probes for Codex and Gemini ended before a usable mock turn. The ordinary startup results below still stand. No fallback to a provider model was attempted.
- **Codex** used the [documented CODEX_PATH setting](https://github.com/agentclientprotocol/codex-acp). Node’s child launch returned EAGAIN even for a trivial local command. [TinyDroid’s process model](https://github.com/zhinea/tinydroid/blob/main/docs/architecture.md) limits fork behavior. A physical phone may behave differently. The proof used Bun with automatic installation and dotenv loading disabled.
- The [pack index](../../../scripts/acp/termux/packages.tsv) lists releases, download URLs and digests. npm archives were checked against release metadata or the locked dependency integrity before computing local SHA-256 pins. The Stakpak and Junie release checks used GitHub release metadata. For Cursor and Devin, a matching observed checksum is only a repeatability check. Use a separately trusted local archive.
- Supplemental libraries came from the Termux glibc repository through a temporary APT list. The pack extracts only selected runtime files from the recorded versions. No system glibc replacement or global library path change. Source builds and package lifecycle scripts stayed disabled for adapters.
- The GitHub Copilot musl trial used the ARM64 libc file from Debian trixie's musl 1.2.5-3.1~deb13u1 in an isolated folder. The package index was checked against the [Debian archive signatures](https://ftp-master.debian.org/keys.html) before extraction. This dependency resolved, but the executable did not complete ACP initialization. No system libraries were replaced.
- Dirac, Nova and Command Code needed extra JavaScript dependencies. The helper uses a separate npm lock for each and disables lifecycle scripts. The Dirac trial used Bun and Termux ripgrep with a pinned WebAssembly sharp package. The Nova test went straight to the CLI entry. Its clean install reached account review, then refused to open a session without an account.
- An existing-program JSON profile and the app’s managed installer are separate routes. A JSON launch does not validate the new download UI, release signing, model billing, permissions, recovery or every optional ACP callback. Keep ACP22 and ACP23 open.

### Additional manual-directory checks

These six cases are separate from the registry denominator.

- [Docker Agent](https://docs.docker.com/ai/docker-agent/features/acp/) 1.175.0 used the [official Linux ARM64 binary](https://github.com/docker/docker-agent/releases/tag/v1.175.0) and a private example agent.yaml with an inactive loopback model. Both the connection test and a new session succeeded. No Docker daemon or model request was needed. [Profile](../../../scripts/acp/termux/profiles/docker-agent.json)
- [Command Code](https://commandcode.ai/docs/acp) 1.100.4. Node exited during startup. Running the same command under Bun with pinned dependencies returned two account methods. The connection test passed and a credential-free session did not open. [Profile](../../../scripts/acp/termux/profiles/command-code.json)
- [Blackbox AI](https://www.blackbox.ai/cli). Both the listed installer and the documented npm package returned HTTP 404 during this check. No program ran.

- [Hermes Agent](https://hermesagent.com/docs/getting-started/termux). The official Android instructions require the standard Termux prefix and flag problems in the canary build. AntiGem uses its own package ID. The Android 3.14 dependency check for Hermes Agent 1.0.6 with ACP also found no wheel for firecrawl-anydoc 0.2.5. The source-only Android psutil dependency was excluded from this wheel check. No Hermes process was launched.
- [OpenHands CLI](https://docs.openhands.dev/openhands/usage/run-openhands/acp). The [CLI project metadata](https://github.com/OpenHands/OpenHands-CLI/blob/main/pyproject.toml) targets Python 3.12. A wheel-only check in the current Termux installation also failed to resolve pydantic-core. No OpenHands process was launched.
- [OpenClaw](https://docs.openclaw.ai/cli/acp) 2026.12.26. The local install with package scripts disabled produced an incomplete lifecycle error and a Node child-process failure. No gateway was connected. Do not infer Android support from a working desktop gateway.

### Ubuntu (PRoot) on this phone

- **Selection**. A confirmed Termux release starts on the native option. If native startup is unconfirmed, Settings suggests Ubuntu. Both routes stay selectable and new profiles do not retarget existing chats.
- **Package plans**. The [41 pinned Ubuntu plans](../../../scripts/acp/termux/ubuntu.tsv) cover 46 registry IDs minus Cortex Code, Corust Agent, Cursor, Devin and VT Code. Those five need an existing command inside Ubuntu. A plan is a setup option, not a successful Linux launch. The Ubuntu route requires a separate review and shares AntiGem’s Ubuntu with Android Dev and REA. It never creates a privileged chroot.
- **Startup boundary**. Termux PRoot 5.1.107.107 and proot-distro 5.12.0 were installed inside TinyDroid. A TinyDroid-only workaround for the missing supplementary group call let the official ARM64 Ubuntu 24.04 image install. See the [guest notes](../../tinydroid.md). Ubuntu reported 24.04.5 in its rootfs metadata. [TinyDroid 0.11.5](https://github.com/zhinea/tinydroid/blob/v0.11.5/core/src/a64/proc.rs#L1504) stubs the [ptrace syscall](https://github.com/torvalds/linux/blob/master/include/uapi/asm-generic/unistd.h) that [PRoot uses](https://proot-me.github.io/). The normal, isolated and minimal launch checks did not execute a guest command. The helper detected this before fetching the agent. The installed [proot-distro](https://github.com/termux/proot-distro) command preview showed the intended working directory with spaces, workspace bind, separate home and package bind and Copilot’s ACP argument.
- **Remaining verification**. No Ubuntu ACP session is claimed. A compatible Android device is needed to check a successful container launch, installation of each Linux package, project access and provider behavior. PRoot shares the Android app’s permissions and is not a security sandbox.

### How to read the installer column

- **Catalog** is the ordinary npm package route in the installed bridge. **In app** means the Android screen downloaded, installed, tested and activated the package. **Downloaded** uses the same operations through the rebuilt bridge, starting with a network download. **Local archive** uses an already downloaded, checksum-matched copy of the same pinned archive and passes through the bridge’s normal acquisition and staging steps. Qwen Code subsequently also passed the in-app download and install flow.
- A dash means the profile uses the existing-program route, the ID is an alias, or no managed installation reached that stage. For a prepared agent, review its local setup in the app or use the equivalent terminal command. The app reads the JSON template from the APK on request. The preparation script takes no provider credentials. The terminal helper never grants access or starts a chat.
- The full sequence for a managed build is source review, acquisition, staging, preflight, connection review, ACP initialization, activation, fresh review and launch. The host rechecks the installation before launch. The app keeps the previous active version on failure. Use the [app setup record](TINYDROID.md) for the UI checks.

### Repeat a local check

1. Use a fresh ARM64 TinyDroid environment and complete local Termux setup. Apply the [TinyDroid workarounds](../../tinydroid.md) before adding packages. Use a clean project, no credentials and one agent at a time.
2. Match the ID, source and exact version in the [table](termux-agents.tsv). Open **Settings → Agents → ACP → Browse ACP agents**. Use the reviewed installer if present, or follow the [profile pack instructions](../../../scripts/acp/termux/README.md).
3. Check the resolved program, arguments, folder and environment. Test the connection and record the ACP version. Activate a tested managed build. Check the profile in **Manage agents**, choose it in **New Chat** and review the command again. Stop at the account screen unless the test explicitly covers a credential-free session.
4. Keep account, session, inference and real tool use as separate observations. End each session and remove the temporary bridge and ADB forwarding after the run.

## Entry results

Of 46 catalog entries, **35** reached account review or a session on a reproducible setup. **30** of those have an [importable Termux profile](../../../scripts/acp/termux/README.md) and five used the standard npm installation. The extra Kilo profile is experimental. Docker Agent and Command Code are two additional directory profiles outside this count. The [tab-separated evidence](termux-agents.tsv) distinguishes catalog and tested versions. The **Session** rows opened without credentials. No prompt was sent to those providers. **Mock reply** required a local-only model configuration and a text-only relay.

### Mock reply · 2

| Entry and version | Route | Installer | Observation |
| --- | --- | --- | --- |
| [OpenCode 2.7.0](../../../scripts/acp/termux/profiles/opencode.json) | Termux package | — | Use Termux OpenCode 2.7.0 with Bun and acp. The pinned 2.6.7 desktop build could not launch its service. The Termux version completed a text turn with a local mock. |
| [Qwen Code 0.33.1](../../../scripts/acp/termux/profiles/qwen-code.json) | Pinned package | In app + local archive | Node ran cli-entry.js with --acp and QWEN_CODE_NO_RELAUNCH. The optional audio extension was skipped. Qwen returned the expected reply and end_turn with a local OpenAI-compatible test model. |

### Session · 3

| Entry and version | Route | Installer | Observation |
| --- | --- | --- | --- |
| [Amp 0.14.0](../../../scripts/acp/termux/profiles/amp-acp.json) | Pinned package | Local archive | The archive needs AntiGem’s ARM64 glibc loader. Use the adapter with no extra arguments. The underlying Amp account is separate. |
| [Dirac 0.6.9](../../../scripts/acp/termux/profiles/dirac.json) | Profile pack | — | The npm launcher excludes Android. The helper uses Bun, a locked dependency set, Termux ripgrep and the WebAssembly version of sharp. A fresh profile opened a session without signing in. |
| [siGit Code 1.7.13](../../../scripts/acp/termux/profiles/sigit.json) | Profile pack | — | The Linux ARM64 agent needs libgcc and an explicit Termux CA bundle. No certificate verification was disabled. |

### Account review · 30

| Entry and version | Route | Installer | Observation |
| --- | --- | --- | --- |
| [Codex 2.18.0](../../../scripts/acp/termux/profiles/codex-acp.json) | Pinned package | Downloaded | Install Bun and Termux Codex. The pinned JavaScript adapter uses CODEX_PATH to reach the Termux executable. It offered three sign-in choices. The prior Node launcher failed to start a child in TinyDroid. |
| [Gemini CLI 0.74.1](../../../scripts/acp/termux/profiles/gemini.json) | Pinned package | In app | Use Node with the bundled JavaScript entry, --acp, TERMUX_VERSION and GEMINI_CLI_NO_RELAUNCH. The optional keytar and PTY installers are unnecessary for startup. |
| Claude Agent 0.120.1 | Catalog install | Catalog | Install Claude Agent from the catalog with Node.js and npm. The app offered the Claude subscription and Anthropic Console sign-in choices. Provider access remains unverified. |
| [Cline 3.0.77](../../../scripts/acp/termux/profiles/cline.json) | Pinned package | Local archive | The npm launcher wanted an unavailable cli-android-arm64 package. Use the publisher’s cli-linux-arm64 archive through the bundled loader with --acp. |
| [Cursor 2026.12.23](../../../scripts/acp/termux/profiles/cursor.json) | Bring an archive | — | System Node could not load the native extension. Use the trusted Cursor archive’s own Node, its index.js, acp, the extra C++ libraries and system certificates. |
| [Google Antigravity 1.6.2](../../../scripts/acp/termux/profiles/antigravity-acp.json) | Pinned package | Local archive | The Linux binary failed directly. Use the bundled loader and the separate arguments acp and --process-per-session. |
| [Kimi Code 2.11.1](../../../scripts/acp/termux/profiles/kimi-code.json) | Pinned package | Local archive | Install Bun and run the pinned main.mjs with acp. Node ran out of heap, then hit a TinyDroid host error with more heap. Bun reached account review. |
| [Grok Build 1.0.122](../../../scripts/acp/termux/profiles/grok-build.json) | Profile pack | — | The generic npm launcher excludes Android. Decompress the verified @xai-official/grok-linux-arm64 archive with Brotli and run agent stdio. |
| [Factory Droid 1.42.0](../../../scripts/acp/termux/profiles/factory-droid.json) | Pinned package | Local archive | The stock launcher excludes Android. Use the verified @factory/cli-linux-arm64 archive, the bundled loader and exec --output-format acp-daemon. The first managed test failed. The same release passed on retry and offered two sign-in methods. |
| [goose 1.64.0](../../../scripts/acp/termux/profiles/goose.json) | Profile pack | — | The verified release archive needed libstdc++ and libgcc in addition to the bundled loader. Use acp. |
| [GitLab Duo 10.11.0](../../../scripts/acp/termux/profiles/gitlab-duo.json) | Pinned package | Local archive | Run the verified raw ARM64 executable with the bundled glibc loader and acp. |
| [Mistral Vibe 3.2.8](../../../scripts/acp/termux/profiles/mistral-vibe.json) | Profile pack | — | Use the bundled loader, zlib and an inherited library search path for the embedded Python runtime. The executable is vibe-acp. |
| [Kiro CLI 3.14.0](../../../scripts/acp/termux/profiles/kiro.json) | Profile pack | — | The CLI needed libgcc, libutil and MALLOC_ARENA_MAX=1 in its profile. Complete Kiro sign-in in the same account environment. |
| pi ACP 0.0.36 | Catalog install | Catalog | The stock npm adapter reached account review with no custom flags. This does not establish access to a Pi provider. |
| DeepAgents 0.1.7 | Catalog install | Catalog | The default npm route initialized ACP v1 and returned account methods. No custom arguments required. |
| [MiniMax Code 0.9.2](../../../scripts/acp/termux/profiles/minimax-code.json) | Pinned package | Local archive | The bootstrap advertised ACP early but failed to start its child. Use the same version of @minimax-ai/code directly with Bun, cli.js and acp. Optional native tools were not verified. |
| [Auggie CLI 1.3.1](../../../scripts/acp/termux/profiles/auggie.json) | Profile pack | — | The default connection deadline expired. Run the pinned JavaScript entry with Node, skip optional native packages and use the extended startup allowance in this profile. |
| [Autohand Code 0.9.16](../../../scripts/acp/termux/profiles/autohand.json) | Pinned package | Local archive | The pinned ARM64 executable reached account review through the bundled loader with --acp. |
| [Bob 2.2.0](../../../scripts/acp/termux/profiles/bob.json) | Pinned package | Local archive | The optional Office installer stopped managed npm setup. The standalone Bob package started with Node and acp. Office integration was excluded. |
| Codebuddy Code 2.192.0 | Catalog install | Catalog | The stock Node.js package initialized through managed installation and returned account methods. File verification can outlast the previous client timeout. |
| [crow-cli 0.1.56](../../../scripts/acp/termux/profiles/crow-cli.json) | Profile pack | — | The Python bundle needed zlib and libutil. Keep the extra library search path for its child process as well as the glibc loader. |
| [Devin 3000.18.13](../../../scripts/acp/termux/profiles/devin.json) | Bring an archive | — | The publisher’s static ARM64 program starts with acp in a private home. The registry supplied no digest. Use an independently trusted archive. |
| GLM Agent 1.21.1 | Catalog install | Catalog | The standard npm installation reached the agent’s account choices without a custom profile. |
| [Harn 0.10.205](../../../scripts/acp/termux/profiles/harn.json) | Profile pack | — | The archive contains optional symlink aliases. The helper omits them and uses the regular harn program with serve acp and libgcc. |
| [Kimchi 1.70.1](../../../scripts/acp/termux/profiles/kimchi.json) | Profile pack | — | Use --mode acp. Set PI_PACKAGE_DIR to the supplied share/kimchi directory and keep the extra native libraries visible. |
| [Kimi CLI (Legacy) 1.52.0](../../../scripts/acp/termux/profiles/kimi.json) | Profile pack | — | The legacy binary needs zlib and the bundled loader. Its argument is acp. This is a different adapter from Kimi Code. |
| [Muse Code 1.5.5](../../../scripts/acp/termux/profiles/muse-code.json) | Profile pack | — | The pinned ARM64 executable uses MUSE_EXPERIMENTAL_ACP=on and the ACP argument. A fresh profile with a longer startup allowance reached account review. The binary is about 478 MiB. |
| [Nova 1.1.71](../../../scripts/acp/termux/profiles/nova.json) | Profile pack | — | Termux npm rejected the full launcher. The helper uses the verified CLI archive, locked npm dependencies and Node. A clean install reached account review. Session creation without sign-in failed. |
| [Qoder CLI 1.2.6](../../../scripts/acp/termux/profiles/qoder.json) | Profile pack | — | The npm dispatcher excludes Android. The prepared wrapper runs the verified Qoder JavaScript entry with Bun and separate stdin and stdout pipes. |
| [Stakpak 0.3.88](../../../scripts/acp/termux/profiles/stakpak.json) | Pinned package | Local archive | The static ARM64 executable starts with acp. Its SHA-256 came from the release asset metadata because the registry entry omitted it. |

### Partial · 2

| Entry and version | Route | Installer | Observation |
| --- | --- | --- | --- |
| [Kilo 7.8.32](../../../scripts/acp/termux/profiles/kilo.json) | Partial | — | Experimental in Termux. A fresh profile opened a session after disabling model refresh and automatic updates. A repeat failed after a DNS-related crash was observed in another startup. Try Ubuntu first if PRoot works on your phone. |
| Poolside 1.0.16 | Partial | — | The bridge negotiated v1, but the program required pool login in a terminal before session/new. No account was used. |

### Blocked · 6

| Entry and version | Route | Installer | Observation |
| --- | --- | --- | --- |
| GitHub Copilot 1.0.129 | Blocked | — | The Android launcher lacked a package. The Linux glibc build trapped in TinyDroid and the musl build timed out. The historical 1.0.45 JavaScript entry lacked an Android PTY. The Ubuntu plan targets 1.0.129. |
| Cortex Code 1.0.73 | Blocked | — | The publisher’s ARM64 program treated acp as a missing script, including with a corrected process name. No working launch confirmed. |
| DimCode 0.5.50 | Blocked | — | The npm launcher tried to fetch a missing Android ARM64 package and received HTTP 404. |
| fast-agent 0.10.66 | Blocked | — | The wheel-only Python resolver could not satisfy PyYAML 6.0.4. No source build was attempted. |
| Junie 4327.12.0 | Blocked | — | The ARM64 launcher crashed in TinyDroid’s native runtime after loading the extra libraries. No working Android setup confirmed. |
| Minion Code 0.1.44 | Blocked | — | Pillow was missing at first. Installing Termux Pillow resolved that dependency, but the remaining jiter dependency lacked an Android wheel. |

### No target · 2

| Entry and version | Route | Installer | Observation |
| --- | --- | --- | --- |
| Corust Agent 0.6.0 | No ARM64 build | — | No Linux ARM64 or Android artifact in the pinned registry. No compatible program was executed. |
| VT Code 0.96.14 | No ARM64 build | — | The pinned release has no Android or Linux ARM64 download. No compatible program was executed. |

### Use v1 · 1

| Entry and version | Route | Installer | Observation |
| --- | --- | --- | --- |
| OpenCode (legacy ID) 2.6.7 | Legacy ID | — | This is the old OpenCode catalog ID. Its archive is identical to the main listing. Termux 2.7.0 selected ACP v1 during a v2 probe. Use OpenCode and v1. |

