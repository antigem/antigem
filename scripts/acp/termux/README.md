# Import an ARM64 Termux profile

Use these profiles in AntiGem’s **local Termux environment**. The [device report](../../../docs/acp_docs/qualification/TERMUX.md) lists the tested versions and how far each agent got. A connection test starts a third-party program and may contact its provider. You may still need an account or a separate CLI.

## Start in Settings

Open **Settings → Agents → ACP → Browse ACP agents** and choose an agent. In **Run in**, choose **Termux**. Install any prerequisites with **Install required tools**. Check which tools will be added to your local environment first.

Choose **Install agent**, review the source and install the files. If the app recognizes the folder, choose **Use prepared agent** instead. For OpenCode, choose **Use Termux OpenCode**. Select a project and test the connection. Use **Activate** if offered and check the profile in **Manage agents** to show it in **New Chat**.

For a separate manual installation, choose **Show terminal command**. This uses the same helper bundled with the app. On older builds that support ACP profile import, use the files below.

## Choose Ubuntu (PRoot)

For an agent without a verified Termux route, select **Ubuntu (PRoot)** on the listing. Choose **Review Ubuntu setup** and read the required downloads before approving. This reuses the Ubuntu environment shared with Android Dev and REA. It installs the [Ubuntu 24.04 image](https://github.com/termux/proot-distro) only when missing. No Android root access is requested.

The [Ubuntu package list](ubuntu.tsv) has 41 release-specific entries. Each row gives the registry ID, version, package type, origin, checksum or npm integrity, and program inside the version folder. The five other entries require an existing Ubuntu command. The supplied installer checks that Ubuntu can start before fetching an agent. **PRoot agent sessions remain unverified** on this TinyDroid version. An agent may need a Linux service or additional libraries.

Agent packages go in separate folders under `$HOME/.antigem-acp-ubuntu`. The app binds only the chosen project, profile home and prepared agent into a PRoot session with a dedicated home for that profile. PRoot shares the Ubuntu filesystem and the Android app identity. Treat the program as having local file and network access. Never delete the shared Ubuntu container to remove an ACP profile.

To use a system program already available in Ubuntu, choose **Use an existing Ubuntu program**. Enter its name or absolute path and put each argument on a separate line. The app never treats a pasted terminal command as an installation request. If Ubuntu cannot start, inspect the diagnostic in the local terminal or return to **Termux**. No agent or profile is automatically switched to another runtime.

## Import a downloaded profile

1. Finish local Linux setup. Open AntiGem’s local terminal. Unpack this folder, keep the files together and change to the folder containing `prepare.sh`. Run `bash prepare.sh` to see the package IDs.
2. Install any missing prerequisite below. Skip tools you already have. Run the preparation command for **one** agent. The helper downloads and verifies files. It does not start the agent.
3. Copy the contents of the matching JSON file from **profiles**. Open **Settings → Agents → ACP → Profiles → Import profile**. Choose **Profile JSON**, paste and choose **Review import**. Leave the path variables intact. Select an existing project or create an empty project folder.
4. Choose **Check without starting** or **Save and check**. Review the command, working folder and access before **Test connection**. In **Manage agents** check the profile. In **New Chat** select it by name. A profile has its own home and may ask you to sign in again.

| Agent | Prerequisite in local Termux | Preparation | Profile |
| --- | --- | --- | --- |
| Codex | `pkg install openssl bun codex` | `bash prepare.sh codex-acp` | [codex-acp.json](profiles/codex-acp.json) |
| OpenCode | `pkg install opencode` | Use the installed command | [opencode.json](profiles/opencode.json) |
| Gemini CLI | `pkg install nodejs-lts` | `bash prepare.sh gemini` | [gemini.json](profiles/gemini.json) |
| Qwen Code | `pkg install nodejs-lts` | `bash prepare.sh qwen-code` | [qwen-code.json](profiles/qwen-code.json) |
| Cline | Bundled loader | `bash prepare.sh cline` | [cline.json](profiles/cline.json) |
| Google Antigravity | Bundled loader | `bash prepare.sh antigravity-acp` | [antigravity-acp.json](profiles/antigravity-acp.json) |
| Kimi Code | `pkg install bun` | `bash prepare.sh kimi-code` | [kimi-code.json](profiles/kimi-code.json) |
| Factory Droid | Bundled loader | `bash prepare.sh factory-droid` | [factory-droid.json](profiles/factory-droid.json) |
| Grok Build | `pkg install brotli` | `bash prepare.sh grok-build` | [grok-build.json](profiles/grok-build.json) |
| MiniMax Code | `pkg install bun` | `bash prepare.sh minimax-code` | [minimax-code.json](profiles/minimax-code.json) |
| Amp | Bundled loader | `bash prepare.sh amp-acp` | [amp-acp.json](profiles/amp-acp.json) |
| Auggie CLI | `pkg install nodejs-lts` | `bash prepare.sh auggie` | [auggie.json](profiles/auggie.json) |
| Autohand Code | Bundled loader | `bash prepare.sh autohand` | [autohand.json](profiles/autohand.json) |
| Bob | `pkg install nodejs-lts` | `bash prepare.sh bob` | [bob.json](profiles/bob.json) |
| Command Code (directory) | `pkg install nodejs-lts npm bun` | `bash prepare.sh command-code` | [command-code.json](profiles/command-code.json) |
| crow-cli | Bundled loader and extra libraries¹ | `bash prepare.sh crow-cli` | [crow-cli.json](profiles/crow-cli.json) |
| Cursor | Bundled loader and extra libraries¹ | `bash prepare.sh cursor /path/to/archive.tar.gz` | [cursor.json](profiles/cursor.json) |
| Devin | Linux setup | `bash prepare.sh devin /path/to/archive.tar.gz` | [devin.json](profiles/devin.json) |
| Dirac | `pkg install nodejs-lts npm bun ripgrep` | `bash prepare.sh dirac` | [dirac.json](profiles/dirac.json) |
| Docker Agent (directory) | Linux setup | `bash prepare.sh docker-agent` | [docker-agent.json](profiles/docker-agent.json) |
| GitLab Duo | Bundled loader | `bash prepare.sh gitlab-duo` | [gitlab-duo.json](profiles/gitlab-duo.json) |
| goose | Bundled loader and extra libraries¹ | `bash prepare.sh goose` | [goose.json](profiles/goose.json) |
| Harn | Bundled loader and extra libraries¹ | `bash prepare.sh harn` | [harn.json](profiles/harn.json) |
| Kilo (experimental) | Bundled loader | `bash prepare.sh kilo` | [kilo.json](profiles/kilo.json) |
| Kimchi | Bundled loader and extra libraries¹ | `bash prepare.sh kimchi` | [kimchi.json](profiles/kimchi.json) |
| Kimi CLI (Legacy) | Bundled loader and extra libraries¹ | `bash prepare.sh kimi` | [kimi.json](profiles/kimi.json) |
| Kiro CLI | Bundled loader and extra libraries¹ | `bash prepare.sh kiro` | [kiro.json](profiles/kiro.json) |
| Mistral Vibe | Bundled loader and extra libraries¹ | `bash prepare.sh mistral-vibe` | [mistral-vibe.json](profiles/mistral-vibe.json) |
| Muse Code | Linux setup | `bash prepare.sh muse-code` | [muse-code.json](profiles/muse-code.json) |
| Nova | `pkg install nodejs-lts npm` | `bash prepare.sh nova` | [nova.json](profiles/nova.json) |
| Qoder CLI | `pkg install bun` | `bash prepare.sh qoder` | [qoder.json](profiles/qoder.json) |
| siGit Code | Bundled loader and extra libraries¹ | `bash prepare.sh sigit` | [sigit.json](profiles/sigit.json) |
| Stakpak | Linux setup | `bash prepare.sh stakpak` | [stakpak.json](profiles/stakpak.json) |

¹ The helper fetches the pinned libraries automatically. **Kilo** opened a session but failed on a repeat, so it is an optional fallback. Try Ubuntu first if PRoot works on this phone.

**Docker Agent** uses an inactive local Ollama example for the connection check. Configure the model in `agent.yaml` in its version folder before using it for a conversation. The example does not install a model or a Docker daemon.

**Cursor and Devin** need your own trusted archive of the exact listed version. Supply its absolute path as the second argument. For example, run `bash prepare.sh cursor /absolute/path/to/agent-cli-package.tar.gz`. Neither listing supplied a publisher checksum. The helper checks for the same bytes used in the trial. That comparison cannot establish publisher identity. Skip these if you cannot establish trust.

## What changes on the phone

- The helper supports the standard and development AntiGem package IDs. It refuses a different prefix or ABI. Never run it as root, from a remote terminal or in a chroot.
- Downloads go under `$HOME/.antigem-acp-termux`. Each package has a versioned directory. Existing directories are left alone. The helper does not run npm lifecycle hooks, change global shell startup files, activate the agent or grant permission.
- An **extra** runtime uses private copies of selected runtime libraries from Termux’s signed glibc package index. The helper verifies the exact archives and libraries before use. It does not install or replace system glibc. A changed or expired archive needs a separately reviewed release. Do not suppress a checksum failure.
- The profiles use the existing-program route. Each launch still needs review. The app does not own these files, repair them or guarantee integrity after preparation. Keep them private. Stop any active session before replacing or removing files. Uncheck the profile in **Manage agents** and remove only its own version directory to uninstall. Keep the shared `lib-1` directory while another profile requires it.
- On TinyDroid only, follow the [package setup guide](../../../docs/tinydroid.md) first. No TinyDroid npm patches are required by the helper on a physical phone.

## Extra routes

- The helper uses a [pinned dependency lock](locks) and `npm ci` for Dirac, Nova and Command Code. It skips optional packages, bin links and lifecycle scripts. Dirac uses Termux ripgrep and the pinned WebAssembly build of sharp. Keep the lock files alongside the helper. These preparations download additional npm dependencies even when you supply the main archive locally.
- Grok Build needs Brotli because the publisher compresses the executable a second time.
- Qoder needs `bun`. Its helper writes a small local shell launcher to pass the agent’s standard input and output through pipes. The wrapper does not log requests.
- MiniMax Code needs `bun`. This route uses the matching main package and avoids the launcher’s secondary download. Optional native tools are outside the startup check.
- For a trusted existing archive, pass its absolute path after the package ID. The helper enforces the same checksum. See [packages.tsv](packages.tsv) for the exact versions, URLs and SHA-256 pins.
