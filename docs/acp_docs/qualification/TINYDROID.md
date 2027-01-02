# Android ACP setup in TinyDroid

1 January 2027 · [ACP21.3](../PROGRESS.md) · [Device setup](../../tinydroid.md)

The test used a single ARM64 TinyDroid instance over loopback ADB and the debug app built after merging main into `acp_support`. No Android Studio emulator, personal account, real project, billable prompt or performance run was used. Keep this evidence separate from physical Android and release qualification.

## Set up the local host

Installed the official aarch64 Termux bootstrap, applied the documented shell and cache workarounds before the first package operation, and installed the core tools, Node.js 24.24.0 and npm 12.2.3. The selected built-in agent was Codex. Its CLI reported 0.180.0 after installation. No sign-in.

npm first aborted inside the TinyDroid filesystem host. A Node process title assignment alone reproduced that crash. Disabling npm’s two title assignments **only in this test environment** let the package manager complete. The app does not change the installed npm scripts.

## First pass

- **Existing program**. Created a private synthetic project. Connected its test adapter via ADB reverse to the local AntiGem API Mock ACP v1 peer. The temporary adapter mapped the test workspace to the mock’s required virtual workspace. No project content was sent. Settings located the program by name, checked and tested it. Checking the profile in Manage agents made its name appear in the compact New Chat picker. Selected it, reviewed the launch and submitted the synthetic repair prompt. Accepted the one-time virtual edit and received the completed tool update and reply.
- **Registry**. Selected Claude Agent from the bundled registry. The Android bridge reviewed the pinned `@agentclientprotocol/claude-agent-acp@0.120.1` package with the Termux Node/npm installation. Retried the download after the TinyDroid fix. Locked 118 packages, installed the files with scripts disabled, tested ACP v1, activated the release and checked its profile. Starting it from New Chat reached the subscription and console sign-in choices. Ended the connection without entering credentials. This establishes initialization and sign-in discovery only.
- **Corrections from the device**. The first catalog screen led with manual entries, setup briefly showed unrelated controls, and connection review could require another tap after a screen transition. An actual ACP chat displayed the built-in agent status. A pending permission also showed a working indicator and a long JSON block. The follow-up changes prioritize packages, keep setup work alive across the review transition, separate real launches from the example, and render recognized command and diff details directly.

## Follow-up on the installed app

- Replaced the debug APK without clearing the sandbox. The profile names and local picker choices survived. The named launch opened the expected program directly for review. V1 initialization and sign-in discovery worked again with the installed Claude adapter. No authentication or paid completion was attempted.
- Ran the synthetic edit again, chose the one-time denial and observed the mock’s failed tool update and ended turn. A further request kept the one-time choices available while scrolling the before/after view and inspecting the original JSON. The compact chat header showed the ACP project. Opened More actions and Agent controls.
- Created a new empty local project through the form. Entered a short program name for a test-only wrapper of the bundled offline agent. Save and check resolved the path. Test connection succeeded and Manage agents opened from the completion screen. Unchecked the PC-dependent mock and checked the local demo. The picker changed immediately. The offline agent completed the built-in sample after one approval.
- Ended the temporary ADB reverse connection and archived only the disposable PC mock profile and launcher in TinyDroid’s private test data. The saved Claude Agent profile and the account-free Offline demo remain available. The demo is a test setup on this installation. The regular product also provides **ACP setup → ACP offline example** without a custom script.

Desktop, remote hosts, other agent packages, physical accessibility and live provider chat still require their own evidence. This initial Android run covered the pinned Claude npm adapter. The [Termux survey](TERMUX.md) records the later package work. A catalog entry may depend on a desktop-only tool, an unsupported package or a separate login. The adapter initialization above does not establish that its underlying vendor CLI can run on Android.

## Initial installed handoff

Built with `./gradlew :app:assembleDebug -Pabi=arm64 -Pchroot=false --max-workers=1` one build at a time. Installed the final debug APK (3.0.0-beta.11, 182, `ai.antidev`) over the previous debug build on TinyDroid. The two checked profiles remained available in Compact and Icon row. The catalog linked back to the saved Claude Agent installation. Its launch review identified the installed adapter and project. No provider sign-in was completed.

With the temporary mock disconnected, selected Offline demo, opened the grouped More actions menu and the empty Agent controls state. Sent a sample request, chose Allow once and received the completed response. Switched picker layouts, restored Compact and returned to the same chat from the drawer. No performance workload or unrelated test suite was run.

## ARM64 Termux package pass

The follow-up used the same guest, debug package and version. Installed OpenCode from the Termux repository and prepared the Codex adapter from the checked profile pack. Used **Profiles → Import profile → Profile JSON** in the app with a disposable project. Both imports passed **Save and check** and **Start connection test** with ACP v1. Both appeared in the compact picker after checking the ACP rows under **Manage agents**. The built-in Codex entry remained separate.

The next APK bundled the setup script, library hashes, package pins, dependency locks and 28 profile files. The ADB installer printed an empty error. The APK read back through ADB matched the build byte for byte by SHA-256, the updated helper was present and the new routes worked. The checked profiles and Termux packages survived the update.

- **Gemini CLI**. Opened the registry entry from Settings, chose **Install agent** and selected the disposable project. The app downloaded and staged the verified package. The launch review showed the Termux Node executable, adapter path, argument, environment names and project. The connection test passed with v1. Activated it and checked the new ACP picker row.
- **Managed installer**. Twelve additional versions went through the bundled Android bridge, each with its own profile. Codex used a network download. Eleven used a matching local archive as the reviewed input. All twelve reached activation and then account review. Factory Droid initially returned unavailable during testing. Its standalone profile passed the same check, and the already staged build passed on a new review with unchanged arguments. The cause of the first failure is unknown.
- **Separate checks**. The [Termux matrix](termux-agents.tsv) keeps managed testing, importable launches, account status and sessions separate. A connection test alone cannot certify provider access, tool behavior, credentials or physical-device compatibility.

## 2 January · Runtime choice

The next installed build defaulted to **This phone** with the full catalog under **All**. The local ARM64 settings offered Termux first for Qwen Code and goose. GitHub Copilot showed **Try Ubuntu (PRoot)**. Switching the choice changed the instructions without changing the local terminal. The review identified the current Ubuntu, package and Node.js requirements. PRoot stopped on the guest execution check before agent download. No fallback profile was launched. The failure and [TinyDroid tracing limitation](../../tinydroid.md#ubuntu-through-proot) are specific to this guest.

With no prepared goose folder, the app detected missing files. The displayed command, run in local Termux, downloaded the archive and verified the extra libraries. **Use prepared agent** filled the reviewed arguments. The app checked the profile, tested the connection and showed it under **Manage agents**. Qwen Code completed the combined **Download and install** path, a separate reviewed connection test, activation and picker selection. The confirmation buttons stayed visible while long commands scrolled.

## 2 January · In-app setup and handoff

Termux now has an in-app preparation action with approval for any missing packages. **Show terminal command** remains available. The first Codex check requested OpenSSL even though the Termux libraries were present. The fixed check uses the Codex executable and requests its dependency during installation. Reopening the listing offered **Install agent** without a redundant OpenSSL request.

- Grok Build 1.0.122 downloaded and installed from the app with no terminal entry. AntiGem opened a prefilled project form, then passed the ACP v1 test. The profile selection survived an APK update.
- Verified the separate **Termux** and **Ubuntu (PRoot)** controls, the Ubuntu review, validation of separate program and argument fields, the failed PRoot launch diagnostic and the unmodified Ubuntu container. Checked the Cursor archive requirement, Kilo’s experimental warning, Docker Agent’s example notice and both catalog filters. The bundled snapshot showed 47 phone options and 107 total entries across the registry and directory.
- In **New Chat**, selected the ACP Codex entry alongside the built-in Codex entry. The adapter offered API Key, ChatGPT and device code. Ended the connection without authentication. OpenCode opened the sample project after choosing **Use an existing sign-in** on a fresh account-free profile. **Agent controls** provided model and session mode choices and eight commands. Sent no provider prompt.
- Closed the idle OpenCode session and confirmed a saved transcript. Fixed an unrelated subagent label on this read-only ACP screen. **New chat** returned to the normal picker workflow.
- Kept the local Claude Agent, Codex, Gemini CLI, goose, Grok Build, OpenCode, Qwen Code and Offline demo profiles. Removed the isolated trial tree, duplicate package copies and temporary ADB tunnels. Retained Termux and Ubuntu for further setup. No provider credentials, physical device, live inference or performance trial was used.

The final ARM64 debug APK built successfully and matched the installed APK by byte comparison. The final check opened OpenCode from the picker, selected **Use an existing sign-in** without supplying credentials, observed the ACP project and session controls, closed the idle session and used the read-only footer’s **New chat** button. The displayed picker still had all eight checked profiles. The focused check did not run a paid prompt or a performance suite.
