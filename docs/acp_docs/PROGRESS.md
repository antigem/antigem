# ACP progress and handoff

[Overview](README.md) · [Roadmap](ROADMAP.md) · [Acceptance](ACCEPTANCE.md) · [App instructions](../../AGENTS.md)

**2 January 2027 · ACP21.3 Android setup and everyday use.** 21/24 phases accepted, 67/72 numbered work items, 21/24 scenario groups and 21/24 exit reviews completed. [Device run](#physical-android) · [Checkpoint history](#local-checkpoints) · [Evidence](EVIDENCE.md#acp23)

**Active work starts at [ACP21.3](ROADMAP.md#acp21)** on `acp_support`. The earlier unsigned checkpoint was `622e8c52`. The current branch includes later Android setup changes. ACP20 remains the last accepted phase. Preserve the pending [ACP22 target matrix](qualification/README.md) and [ACP23 deployment reviews](release/README.md). Distribution remains withheld.

This app track has independent identifiers. Record any actual cross-platform or Device Link work in the [shared log](../multiplatform_guide/PROGRESS.md) under its owning phase too. No app plan entry accepts or reschedules those phases. The standalone Rust agent's release review remains independent.

## Ledger

| Phase | Scope | State | Work | Scenario | Exit |
| --- | --- | --- | --- | --- | --- |
| <a id="acp00"></a>[ACP00](ROADMAP.md#acp00) | Freeze the compatibility contract | Accepted | 3/3 | [T00 passed](EVIDENCE.md#acp00) | Reviewed |
| <a id="acp01"></a>[ACP01](ROADMAP.md#acp01) | Preserve identities and existing chats | Accepted | 3/3 | [T01 passed](EVIDENCE.md#acp01) | Reviewed |
| <a id="acp02"></a>[ACP02](ROADMAP.md#acp02) | Build the duplex connection | Accepted | 3/3 | [T02 passed](EVIDENCE.md#acp02) | Reviewed |
| <a id="acp03"></a>[ACP03](ROADMAP.md#acp03) | Own subprocesses on the execution host | Accepted | 3/3 | [T03 passed](EVIDENCE.md#acp03) | Reviewed |
| <a id="acp04"></a>[ACP04](ROADMAP.md#acp04) | First complete v1 chat | Accepted | 3/3 | [T04 passed](EVIDENCE.md#acp04) | Reviewed |
| <a id="acp05"></a>[ACP05](ROADMAP.md#acp05) | Run v2 Preview beside v1 | Accepted | 3/3 | [T05 passed](EVIDENCE.md#acp05) | Reviewed |
| <a id="acp06"></a>[ACP06](ROADMAP.md#acp06) | Browse the whole catalog | Accepted | 3/3 | [T06 passed](EVIDENCE.md#acp06) | Reviewed |
| <a id="acp07"></a>[ACP07](ROADMAP.md#acp07) | Give users precise profile control | Accepted | 3/3 | [T07 passed](EVIDENCE.md#acp07) | Reviewed |
| <a id="acp08"></a>[ACP08](ROADMAP.md#acp08) | Install, update and repair | Accepted | 3/3 | [T08 passed](EVIDENCE.md#acp08) | Reviewed |
| <a id="acp09"></a>[ACP09](ROADMAP.md#acp09) | Connect accounts and sign in | Accepted | 3/3 | [T09 passed](EVIDENCE.md#acp09) | Reviewed |
| <a id="acp10"></a>[ACP10](ROADMAP.md#acp10) | Restore, list and manage sessions | Accepted | 3/3 | [T10 passed](EVIDENCE.md#acp10) | Reviewed |
| <a id="acp11"></a>[ACP11](ROADMAP.md#acp11) | Adapt controls to each agent | Accepted | 3/3 | [T11 passed](EVIDENCE.md#acp11) | Reviewed |
| <a id="acp12"></a>[ACP12](ROADMAP.md#acp12) | Render complete working conversations | Accepted | 3/3 | [T12 passed](EVIDENCE.md#acp12) | Reviewed |
| <a id="acp13"></a>[ACP13](ROADMAP.md#acp13) | Answer approvals and questions safely | Accepted | 3/3 | [T13 passed](EVIDENCE.md#acp13) | Reviewed |
| <a id="acp14"></a>[ACP14](ROADMAP.md#acp14) | Serve scoped v1 file requests | Accepted | 3/3 | [T14 passed](EVIDENCE.md#acp14) | Reviewed |
| <a id="acp15"></a>[ACP15](ROADMAP.md#acp15) | Manage terminals and running work | Accepted | 3/3 | [T15 passed](EVIDENCE.md#acp15) | Reviewed |
| <a id="acp16"></a>[ACP16](ROADMAP.md#acp16) | Connect approved MCP services | Accepted | 3/3 | [T16 passed](EVIDENCE.md#acp16) | Reviewed |
| <a id="acp17"></a>[ACP17](ROADMAP.md#acp17) | Show native children and return work | Accepted | 3/3 | [T17 passed](EVIDENCE.md#acp17) | Reviewed |
| <a id="acp18"></a>[ACP18](ROADMAP.md#acp18) | Operate across devices and headless hosts | Accepted | 3/3 | [T18 passed](EVIDENCE.md#acp18) | Reviewed |
| <a id="acp19"></a>[ACP19](ROADMAP.md#acp19) | Use ACP everywhere in the app | Accepted | 3/3 | [T19 passed](EVIDENCE.md#acp19-resumed-on-intel-macos) | Reviewed |
| <a id="acp20"></a>[ACP20](ROADMAP.md#acp20) | Handle extensions and future releases | Accepted | 3/3 | [T20 passed](EVIDENCE.md#acp20) | Reviewed |
| <a id="acp21"></a>[ACP21](ROADMAP.md#acp21) | Finish daily use and self-service recovery | Evidence pending | 2/3 | [T21 partial](EVIDENCE.md#acp21) | Pending |
| <a id="acp22"></a>[ACP22](ROADMAP.md#acp22) | Prove interoperability and performance | Evidence pending | 0/3 | [T22 partial](EVIDENCE.md#acp22) | Pending |
| <a id="acp23"></a>[ACP23](ROADMAP.md#acp23) | Release, maintain and roll back | Evidence pending | 2/3 | [T23 partial](EVIDENCE.md#acp23) | Pending |

Keep the numbered checklist in [ROADMAP.md](ROADMAP.md) authoritative. Use Planned, Active, Source complete, Evidence pending, Blocked, Accepted or Reopened. Mark source complete only when all three numbered items are done. Record evidence per target. Keep failed, unrun, blocked and unavailable cases visible. A missing live run cannot be replaced by a fixture. Reopen affected rows if later work invalidates the claim.

<a id="decisions"></a>

## Decisions and proposed defaults

| Topic | Direction for this plan | Still to establish |
| --- | --- | --- |
| User scope | First-class app ACP, v1 and the newer dialect, future extensibility, complete browsing, manual agents and detailed user control | Actual supported combinations, measured usability and release readiness |
| Execution | Following the Go/Kotlin discussion, put app-managed ACP in existing agy_ide_bridge, Kotlin for common app behavior and OS adapters. Keep standalone Rust separate. | ACP00 records exact library and deployment results. Confirm genuinely new or conflicting platform choices before implementation under app rules. |
| Host reach | Target existing Android, Termux, chroot, desktop, linked and headless design. Keep remote-only phone support and offline Local isolation. | Availability per artifact, OS restrictions, signed packaging and authenticated remote operations |
| Go upgrade | Owner approved the latest stable Go release for the bridge on 28 December 2026. The reviewed candidate is 1.27.5. | ACP00 qualified 1.27.5 for the offline matrix. Use generated vocabulary and host-owned Go codecs. Live platform qualification remains open. |
| Versions | v1 enabled by default, v2 Preview explicitly selectable, experimental extensions separately gated | Confirm current upstream stability and move defaults only with compatibility evidence |
| Catalog and installation | Public registry, manual entry and reviewed custom sources. Proposed managed installs where permitted, pin versions and preserve existing installations. | Channel policies, trust anchors, integrity gap handling, dependency licensing and live package trials |
| Permissions | Least access, owner approval, no credential borrowing, exact grants, protected history and local-only diagnostics by default | Retention limits and measured resource defaults by target |
| Delegation | Prefer notify-only when a trusted continuation path is unavailable. Preserve one owner for delivery. | Budgeted parent continuation and native or Rust integration require their own host evidence |

## Handoff history

### 1–2 January 2027 · ACP22.1 · ARM64 Termux and Ubuntu setup

[Agent results](qualification/TERMUX.md) · [Importable setups](../../scripts/acp/termux/README.md)

Checked all 46 registry entries individually. Of these, 35 consistently reached account review or further. OpenCode and Qwen Code completed local mock turns. The other 11 include two partial results, six blockers, two missing ARM64 targets and the old OpenCode ID. There are six additional directory checks. The pack contains 30 profiles for successful registry entries, one experimental Kilo profile and two directory profiles. The Ubuntu route reuses the local PRoot container on request. TinyDroid failed the guest execution check, so Ubuntu qualification remains open.

Tracked catalog discovery, package availability, initialization, account review, session creation and local text-only mock responses separately. The two OpenCode IDs point to one product. Fresh profile tests used no paid provider or personal credentials. No performance work or phase acceptance. Retain the existing release holds.

### 1 January 2027 · ACP21.3 · Android setup and profile selection

The owner prioritized an understandable first chat and deferred performance work to the end. Keep the existing qualification results and open gates. [TinyDroid notes](qualification/TINYDROID.md) cover the setup, package, sign-in boundary and a scripted chat. No participant study or physical device claim.

- **Settings → Agents → ACP** owns local setup. **Manage agents** stores profile IDs in a separate device preference. Changing membership neither restarts built-in services nor launches a program.
- **New Chat** can open a named configured profile directly for a fresh host and command review. Keep manual setup, comparison, advanced controls, portable profiles and recovery available. Unknown permission subjects must remain visible.
- Android accepts pinned Node.js package plans through the existing managed store. [ARM64 Termux](qualification/TERMUX.md) records the additional release-specific adapters and the limits of device testing. The host checks identity and files independently. No general desktop binary fallback. Keep unreviewed package and host combinations withheld.


<a id="physical-android"></a>

### 29 December 2026 · Physical Android · ACP21–23

The owner requested ADB installation and physical testing on the connected phone. ADB found one authorized physical OnePlus CPH2487, Android 16 (API 36), ARM64. Use the separate debug package `ai.acptest` with synthetic data. The existing stable and developer installations are outside this run. The reference is pre-ACP `a4a3b1e0` (code 179). The candidate is `380aa814` (code 180). No provider account, paid operation, participant study or distribution authorized.

- **ACP23.2** · [Installed upgrade](qualification/ANDROID.md#installed-upgrade-and-package-size). Updated 179 → 180 in the isolated app. Both installed APK hashes matched. All 41 closed files were intact before first launch. The app retained the On-device selection and notification permission. A native unsent new-chat marker was already lost on a force-stop of 179 before the upgrade.
- **ACP21.3** · Found ACP under Settings → Agents, toggled and restored all three display controls, checked empty history and opened recovery without a configured local runtime. Checking each repair by code.
- **ACP22.1–2** · [Five launch pairs per build and three SDK combinations](qualification/ANDROID.md#a1--launch-and-idle-samples). The candidate's first median was slower by 164 ms cold and 22 ms hot. Run a reverse comparison. The Android bridge passed both example dialects and all three independent model-free SDK combinations. A half-hour workload is in progress.
- **ACP23.2** · [Restart and holds](qualification/ANDROID.md#acp23--interrupted-operation-and-holds) preserved an unconfirmed receipt, denied a duplicate prompt and rejected a stale approval. The preview-only and full holds behaved as intended.

<a id="local-checkpoints"></a>

### 29 December 2026 · Local checkpoints and testing pause

The owner requested local commits for all work to date and deferred the remaining testing. The changes are in Git. Do not reapply the earlier handoff patches. No push, installation, signing or publication took place.

| Phase | Local commit | Status or next evidence |
| --- | --- | --- |
| ACP19 | `c12af8c8` | Accepted for scripted clients |
| ACP20 | `047ad4bd` | Accepted for scripted clients |
| ACP21 | `315cbd42` | [First-time and expert guided trials](REPAIR_TESTS.md#guided-sessions-still-required), installed upgrades, narrow layouts and real screen readers |
| ACP22 | `472878f7` | [Provider and physical host trials](qualification/README.md), longer memory observations and the [usability study](qualification/USABILITY.md) |
| ACP23 | `622e8c52` | [Installed rollback, package review and target sign-off](release/README.md#rollback-rehearsal) |

When the owner resumes testing, read [AGENTS.md](../../AGENTS.md) first. The owner handles installs. Live provider trials require a separately authorized environment and scope. Keep the [missing native transcript recordings](EVIDENCE.md#acp19-resumed-on-intel-macos) visible in the wider Android results. Preserve the unsigned release holds until the relevant reviews are complete.

### 29 December 2026 · ACP23 · Local release rehearsal

The [unsigned source freeze](release/inputs.json) covers fifteen target configurations with separate decisions per feature. All are withheld. The host can pause admissions independently of cleanup, and profile recovery cannot replace a newer data format. The [rehearsal](EVIDENCE.md#acp23) exercises closed backups and an interrupted turn. Installed upgrades, signed packages, reviewer approval and all missing ACP21–22 evidence remain prerequisites to any release.

### 29 December 2026 · ACP22 · Local qualification

[Scope and measurements](qualification/README.md) cover the two pinned schemas, all method directions, the independent SDK examples, registry differences, stress checks and client regressions. The shared-worker review race affecting ACP17/18 and the ACP10 draft clear/read race were reproduced, repaired and retested. Two local 30-minute runs each completed 100 sessions. The registry, hardware, full protocol and study gates remain open. The [tally](../../scripts/acp/study.py) is an offline aid with no participant data. No public compatibility claim.

### 29 December 2026 · ACP21 · Live evidence pending

Android and desktop have ACP Settings entry points, private display controls, local storage management and searchable help. Diagnostics use local observations and optional bounded stage recording. Copying requires a preview and explicit action. The [repair evidence map](REPAIR_TESTS.md) names automation, remaining real-host cases and the first-time and expert study. Keep the study, actual screen reader output and installed upgrade checks open. [Results](EVIDENCE.md#acp21).

### 29 December 2026 · ACP20

The writer can inspect the current protocol, unavailable calls, opaque input counts and recognized launch flags separately. A vendor may offer an expiring scalar display. The user reviews each mapping. Host and client reject mandatory unsupported extensions before launch. The operator can disable new preview launches independently. The offline matrix tracks both unstable overlays. [Contract](PROTOCOL.md#acp20-compatibility-review) · [Evidence](EVIDENCE.md#acp20).

<a id="resume-acp19"></a>

### 29 December 2026 · ACP19 · Resumed from `6d6329d1`

[Implementation and recovery](EXPERIENCE.md#acp19--app-callers-and-thread-transfers) · [Results and omissions](EVIDENCE.md#acp19-resumed-on-intel-macos)

- **ACP19.1** · Android routes generic alerts to the live owner. Signed home links, project entry, Teams group turns and Jarvis management share the selected host. A task review authorizes one dedicated worker. A stopped or interrupted request cannot trigger a retry, speech, a fabricated review verdict or reassignment to a new manager. A private receipt lookup survives withdrawal.
- **ACP19.2** · Both clients retain independent sessions, attribution and queues. A switch may leave a quota-limited account. The destination and any shared context are rechecked after the receipt write. Active specialist work blocks replacing the thread. Reopened history stays read-only.
- **ACP19.3** · The test coordinator and Agent MCP use the same typed interface. Real Rust and native adapters remain outside this change. The sibling Rust phase stays paused.

The [original handoff](EVIDENCE.md#acp19) records the interrupted Linux checks. It remains in Git history. No push or publication.

### 29 December 2026 · ACP18

Device Link now has five individually granted ACP conversation operations, a lightweight viewer path, one writer, approved observers and a text-only handoff. The existing full bridge uses an explicitly activated owner. The Linux operator can review a configured process and control it from the private console. Borrowed readers retain their original scope. [Results and recovery](EVIDENCE.md#acp18).

### 29 December 2026 · ACP17

Agent-owned branches now have scoped history, nested ownership, linked message views, child-specific decisions and cancellation. App-owned worker sessions use a separate review and return service. A durable event and receipt deliver the authorized public report without automatically prompting the parent. Explicit return, grouping, interrupted-parent recovery and held background work are separate operations. [Results and recovery](EVIDENCE.md#acp17).

### 29 December 2026 · ACP16

A session with profile policy mcp asks for a fresh selection after account review and before creating or restoring the session. The bridge reads the host’s existing server catalog, verifies selected declarations and mediates approved tools with short-lived identities. Status distinguishes transmission, connection, negotiated tools and successful use. Separate grants route file and command effects into the live review UI. [Results and recovery](EVIDENCE.md#acp16).

### 29 December 2026 · ACP15

The v1 terminal lifecycle now runs approved commands with a bounded tail, deadlines, explicit process supervision and owner-only inspection. Wait cancellation, kill and release have separate meanings. The v2 panel uses fresh per-item capability tokens and shows paused work, process references and exit status even while the foreground is idle. A prior PID never authorizes an action. [Results and recovery](EVIDENCE.md#acp15).

### 29 December 2026 · ACP14

Reviewed v1 reads and writes now use the active host’s project and additional-root identities, live child boundaries, exact disk and Android editor revisions, escaped change previews, checkpoint reconciliation and explicit undo. Read and write withdrawal are independent. Desktop deals with saved host copies. No implied access for a URI, symlink, v2 callback or a different account. [Results and recovery](EVIDENCE.md#acp14).

### 28 December 2026 · ACP13

A typed decision inbox handles permission choices, form validation, external websites and concurrent child requests. Android’s generic notification opens the original chat. Only the host accepts decisions and the first authorized winner consumes the request. [Results and recovery](EVIDENCE.md#acp13).

### 28 December 2026 · ACP12

Shared ACP chats now support reviewed attachments, a bounded event projection, inert agent output, explicit media previews, local search and editable text export. The composer exposes ACP slash choices and local profile mentions. Displayed content never grants tools. [Results and recovery](EVIDENCE.md#acp12).

### 28 December 2026 · ACP11

Controls and command lists now follow the peer on both versions. An ignored required value holds the prompt until explicit resolution. The profile supports provisional inspection, scope-limited instructions and first-message context. Confirm candidate values again after model changes. [Results and recovery](EVIDENCE.md#acp11).

### 28 December 2026 · ACP10

Separate local and agent history, versioned attachment, per-session replay boundaries, recovery cursors, draft persistence and reviewed fresh context now work with the synthetic history agent. Read-only history never renews authority and stale native work is fenced. [Results and recovery](EVIDENCE.md#acp10).

### 28 December 2026 · ACP09

Agent-managed authentication and separate private terminal login are now available for reviewed local profile chats. Browser URLs need user approval. Account changes freeze new work and invalidate stale approvals, while existing local history remains independent. [Results and recovery](EVIDENCE.md#acp09).

### 28 December 2026 · ACP08

Managed setup now separates inspection, acquisition, staging, handshake, activation and approved chat launch. The host leases each live installation and retains rollback versions. The app can also run an explicitly reviewed existing program. Package managers and live accounts still need independent qualification. [Results and recovery](EVIDENCE.md#acp08).

### 28 December 2026 · ACP07

Guided and advanced profile drafts now use one versioned model. Preflight is separate from a one-time, reviewed initialization test. Bind secret aliases on the selected bridge. A new bridge needs a new binding. Editor history is private and independent of active chats. [Results and recovery](EVIDENCE.md#acp07).

### 28 December 2026 · ACP06

The shared browser reads the attributed public snapshot and separate setup directory offline. Exact source identity survives imports, preview selection, filtering, favorites, comparison and rollback. Host support stays unknown without evidence. No registry entry can execute from discovery. [Results and recovery](EVIDENCE.md#acp06).

### 28 December 2026 · ACP05

V1 and opt-in v2 Preview now coexist in the local example. Separate activity and insertion state protects the queue, including background and agent-owned child events. [Results and recovery](EVIDENCE.md#acp05).

### 28 December 2026 · ACP04

The local ACP example now runs through the app and compiled Go host. The review and chat cover one-use permissions, queue takeover, streamed text, stopping and reading saved transcripts. This is a built-in example only. [Results and recovery](EVIDENCE.md#acp04).

### 28 December 2026 · ACP03

Added the local Go process owner, reviewed launch and trust decision, bounded admission, scoped viewer leases, durable receipts and authenticated fixture-only service. Native and linked agent routes remain separate. [Results and recovery](EVIDENCE.md#acp03).

### 28 December 2026 · ACP02

Implemented bounded, generation-scoped stdio messages and distinct v1/v2 initialization. Added reply tickets, snapshot cursors, overload accounting and cancellation handling. No externally accessible relay. [Results and recovery](EVIDENCE.md#acp02).

### 28 December 2026 · ACP01

Added the ACP family, pinned ownership index, account and workspace gates and shared discovery. Native defaults and on-device isolation stay intact. [Results and recovery](EVIDENCE.md#acp01).

### 28 December 2026 · ACP00

Locked both dialects and separate experimental overlays, generated the baseline vocabulary, added an isolated two-way test peer and moved the bridge to Go 1.27.5. Chose host-owned standard-library framing and validation with the external SDKs confined to a comparison module. The app has no ACP launch entry yet. [Results and recovery](EVIDENCE.md#acp00).

### 28 December 2026 · Toolchain clarification

The owner permits updating Go. The candidate comparison now starts with Ironpark on the latest stable release. The module directive and release settings remain unchanged during planning. Reviewed the tagged method and update names, registry IDs, roadmap counts, local links and example profile syntax. No implementation acceptance or executable test results.

### 28 December 2026 · Documentation baseline

The [original proposal](DISCUSSION.md) is preserved. The [architecture](ARCHITECTURE.md) links the app services inspected. [Protocol coverage](PROTOCOL.md) and [the research record](INVENTORY.md) distinguish the tagged schemas, unstable overlays, registry metadata and actual runtime behavior. The [editor](PROFILES.md), [user journeys](EXPERIENCE.md), [repair cases](RECOVERY.md) and [evidence gates](ACCEPTANCE.md) describe target behavior. No runtime changes or phase acceptance. No changes to the other repository or migration totals.

### Future handoff template

- Date, phase, step IDs, scope, state and counts.
- Source revision, changed surfaces, decisions and expected behavior.
- Actual checks and results per version and host. Include exact gaps and recovery evidence.
- Open issues, owner, rollback or safe restart point and next useful step.
- Link the corresponding compatibility record, release review and any overlapping app phase.

