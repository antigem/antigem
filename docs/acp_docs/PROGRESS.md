# ACP progress and handoff

[Overview](README.md) · [Roadmap](ROADMAP.md) · [Acceptance](ACCEPTANCE.md) · [App instructions](../../AGENTS.md)

**29 December 2026 · ACP19 active, paused for transfer to another PC.** 19/24 phases accepted, 58/72 numbered work items, 19/24 scenario groups and 19/24 exit reviews completed. [Partial evidence](EVIDENCE.md#acp19)

**Next step** — [Resume ACP19.1 and ACP19.2](#resume-acp19). Rebuild the test peers and repeat the interrupted Android check first. ACP18 (`cb5c6d2c`) is the last accepted phase.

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
| <a id="acp19"></a>[ACP19](ROADMAP.md#acp19) | Use ACP everywhere in the app | Active | 1/3 | [T19 partial](EVIDENCE.md#acp19) | Pending |
| <a id="acp20"></a>[ACP20](ROADMAP.md#acp20) | Handle extensions and future releases | Planned | 0/3 | T20 pending | Pending |
| <a id="acp21"></a>[ACP21](ROADMAP.md#acp21) | Finish daily use and self-service recovery | Planned | 0/3 | T21 pending | Pending |
| <a id="acp22"></a>[ACP22](ROADMAP.md#acp22) | Prove interoperability and performance | Planned | 0/3 | T22 pending | Pending |
| <a id="acp23"></a>[ACP23](ROADMAP.md#acp23) | Release, maintain and roll back | Planned | 0/3 | T23 pending | Pending |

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

<a id="resume-acp19"></a>

### 29 December 2026 · ACP19 · PC handoff

Continue in **antiGem** on `acp_support`. Locate `ACP19: Checkpoint multi-agent chat and app callers for PC handoff` in local Git history. The owner asked to save unfinished work. Keep this commit intact and finish ACP19 in a separate local commit once [T19 and the exit review](ROADMAP.md#acp19) pass. Leave ACP20–23 pending until then. No push or publication. The sibling Rust agent's P20 remains paused.

**What is already here**

- **ACP19.1, partial.** Android's `ChatViewModel` installs Teams and Jarvis for an eligible live ACP chat. `AcpIntegrationsUi` handles individual permission and task review. `AcpTeamSession` and `TurnRunner` wait for an assignment result. `JarvisMcp`, `JarvisTasks` and `JarvisController` keep the requesting manager as owner. Home actions, widgets, chat links and the project picker have initial routes. Test these Android adapters separately from the shared service.
- **ACP19.2, partial.** [AcpThread](../../app/src/main/java/ai/antigem/data/agent/acp/AcpThread.kt), `AcpThreadUi` and `AcpChatBackend` hold individual sessions, merge attributed messages for display and save transfer receipts. Android and desktop intercept interactive text after an explicit primary switch. Existing queues keep their own destination. Dedicated delegation still uses ACP17 assignments.
- **ACP19.3, complete for the requested fake caller.** [AcpWorkService](../../app/src/main/java/ai/antigem/data/agent/acp/AcpIntegrations.kt) exposes route, request, receive and interrupt. `AcpAssignments.forCaller` and the Go bridge partition receipts by consumer. The coordinator and Agent MCP are test callers only. Native AGY and Codex keep their own adapters. No Rust implementation or new model service was added.

**Remaining work in order**

1. Follow the [fresh checkout commands and results](EVIDENCE.md#acp19). Check `AGENTS.md` and local changes first. The previous Android log ended before a final result. Do not count ACP18's Android XML as ACP19 evidence.
2. **ACP19.1** · In `AgentNotifier`, `AttentionHub` and `AcpChatBackend.openDecisions`, cover pending specialist and worker approvals, app requests and unread reports. The existing collector watches only the root inbox. Keep notifications generic and open-only. Test the owning panel on cold start, hidden or stale links, malformed replies, widget availability, project selection and Local isolation.
3. Exercise `AcpTeamSession` through `TurnRunner` with the scripted worker. Review the breadth of `TeamCore.setupFor` persona context, token exclusion and unsupported Teams direct messages. Test Jarvis start, stop, follow-up, manager isolation, ambiguous short task IDs, restart and revocation. Check that an unread report stays recoverable by its original owner if access changes between completion and acknowledgment. No automatic resubmission, second scheduler, spoken content or parent inference.
4. **ACP19.2** · Verify leaving a quota-exhausted primary for a usable destination. Both currently pass through the same quota guard. Block exhausted destinations. Test an unavailable original, return with only missing messages, in-flight specialists when switching chats, and queue or context changes during the disk write in `AcpThread.send`. Preserve unsent drafts and receipts. Add a desktop `AcpChatPaneTest` that drives the actual picker, review and send controls.
5. Finish T19, the [common checks](ACCEPTANCE.md#common) and recovery. Repeat Android, desktop and Go regressions with fresh fixtures. Record exact counts, skips and untested platforms. Recheck the [built-in guide](../../app/src/main/guide/app.md) and `EXPERIENCE.md` against final behavior. Update the checklist, ledger and both progress logs before committing the completed phase locally.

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
