# Execution and app ownership

[Roadmap](ROADMAP.md) · [Wire behavior](PROTOCOL.md) · [Host decisions](PROGRESS.md#decisions)

Use the existing **agy_ide_bridge** executable as the ACP client on the execution host. A shared Kotlin backend projects that service into AntiGem. Keep connection ownership independent of a screen, Teams, Jarvis or the embedded Rust model loop. An external agent remains a separate program with its own access and billing. These are proposed boundaries for the app.

```mermaid
flowchart TB
  UI[Phone or desktop viewer] --> K[Shared Kotlin chat backend]
  K -->|Private local calls| G[Go ACP manager on agent host]
  K -->|Approved named operations| L[Device Link]
  L --> G
  C[Teams, Jarvis, future Rust coordinator] -->|Scoped service calls| G
  G --> P[Process owner and policy]
  G --> J[Receipt journal and event pages]
  G --> V[Selected v1 or v2 codec]
  V <-->|Private stdio| A[One approved agent or adapter]
  G -->|Authorized decisions only| UI
```

### Starting points in the app

| Read the live code | Reuse or extend |
| --- | --- |
| [Bridge entry](../../agy_ide_bridge/main.go), [Codex manager](../../agy_ide_bridge/pkg/codex/manager.go), [process groups](../../agy_ide_bridge/pkg/procgroup/), [phone environment](../../agy_ide_bridge/pkg/phoneenv/) | Put the manager in a proposed `pkg/acp`. Follow the long-lived connection, bounded notification and pending-question patterns. ACP has independent framing, capabilities and shutdown. Never assume one process can serve all accounts. |
| [Host services](../../agy_ide_bridge/pkg/devicelink/services.go), [headless](../../agy_ide_bridge/pkg/headless/), [linked Kotlin services](../../app/src/main/java/ai/antigem/data/devicelink/LinkedServices.kt) | Existing registry is read-oriented. Introduce versioned, explicitly granted operations before execution. Keep the existing mux, agent sockets and arbitrary RPC private. |
| [AgentKind](../../chat-models/src/main/java/ai/antigem/domain/model/AgentKind.kt), [Conversation](../../chat-models/src/main/java/ai/antigem/domain/model/Conversation.kt), [desktop owner](../../desktop/desktopApp/src/main/kotlin/ai/antigem/desktop/profile/ProfileScope.kt) | One generic family and persistent per-profile ID. Preserve native enum names and data. Represent an ACP agent that needs no login independently from the existing Local-only account type. No enum per registry item. |
| [Backend](../../app/src/main/java/ai/antigem/data/agent/AgentChatBackend.kt), [Codex client](../../app/src/main/java/ai/antigem/data/agent/codex/CodexBridgeClient.kt), [desktop generation](../../desktop/desktopApp/src/main/kotlin/ai/antigem/desktop/transport/BridgeGeneration.kt), [desktop chat](../../desktop/desktopApp/src/main/kotlin/ai/antigem/desktop/session/DesktopChatSession.kt) | Shared JVM-compatible ACP transport interface, reducer and backend with injected clocks, media, host capabilities and dispatchers. Keep Android-only dependencies outside shared logic. Support foreground refresh, stop, queue interruption, trimmed tails, older pages and detail fetch. Gate unsupported native fork and checkpoint actions. |
| [Session store](../../app/src/main/java/ai/antigem/data/agent/ChatSessionStore.kt), [queue](../../app/src/main/java/ai/antigem/data/agent/queue/MessageQueueManager.kt), [cursor](../../chat-engine/src/main/java/ai/antigem/domain/chat/BridgeEventCursor.kt), [desktop journal](../../desktop/desktopApp/src/main/kotlin/ai/antigem/desktop/session/SessionJournal.kt) | One sender for a pending item. Retain durable queue decisions, draft ownership, pending attachments and reconnect position. A transport cursor alone cannot establish agent delivery. |
| [Bound secrets](../../app/src/main/java/ai/antigem/data/security/BoundSecrets.kt), [profile rules](../multiplatform_guide/06.md), [Settings](../multiplatform_guide/SETTINGS.md) | Bind secrets and preferences to the actual owner. Inject target-side capabilities. Never forward all phone variables or account tokens to another installation. |
| [Team engine](../../app/src/main/java/ai/antigem/data/teams/engine/EngineRunner.kt), [sessions](../../app/src/main/java/ai/antigem/data/teams/engine/EngineSessions.kt), [Jarvis](../../app/src/main/java/ai/antigem/data/jarvis/JarvisTasks.kt) | Reuse service calls without a visible chat, share one scheduler receipt and use explicit ACP completion events. Do not infer completion by watching text settle. |

<a id="migration"></a>

## Specific migration risks in the current app

| Existing behavior | Required change and regression |
| --- | --- |
| [Conversation](../../chat-models/src/main/java/ai/antigem/domain/model/Conversation.kt) defaults to AGY and has generic parent and nesting fields. | Allocate an opaque app conversation ID for every binding, including children. Store profile and native ID in an owner-scoped mapping. Missing ACP metadata must never fall through to AGY. Preserve legacy defaults for actual old records. Render an unavailable-profile state when appropriate. |
| [QueueKey](../../app/src/main/java/ai/antigem/data/agent/queue/MessageQueueManager.kt) has agent, chat and server. Two agents can both return `session-1`. | Use the unique app chat ID in the queue. Validate the immutable binding on every dispatch, including after a draft becomes a saved session. Test two accounts with identical peer IDs and one renamed profile. Queue and attachment storage must remain separate. |
| Queue steering currently checks `AgentKind.CODEX`. `ChatSessionStore.stop` pauses the queue before interrupting. | Preserve the Codex rule. Add a separate version- and state-aware ACP ability. Start serialized, gate steering on the exact active epoch and user choice, and keep slash commands out of automatic steering. Handle Stop before, during and after the write boundary. A local pause is not a peer stop receipt. |
| [ChatCompletionMonitor](../../app/src/main/java/ai/antigem/data/agent/ChatCompletionMonitor.kt) watches sidebar activity with a delay. [HiddenChats](../../app/src/main/java/ai/antigem/data/agent/HiddenChats.kt) and [pins](../../app/src/main/java/ai/antigem/data/agent/PinnedChatsStore.kt) use chat IDs. | Exclude ACP from guessed completion. Feed a confirmed foreground event once into the permitted notification path. Maintain separate assignment settlement. Apply app IDs to quiet, pin, notification and memory keys. A temporarily unknown state must not buzz, announce or advance the queue. |
| `ChatSessionStore.onTurnEnded` is wired to main chat only. Teams and Jarvis have independent lifetimes. | Route by original owner even when the user changes screens. Do not send a team completion into the current conversation. Background-only updates never trigger a second main-queue callback. |
| [Desktop build](../../desktop/desktopApp/build.gradle.kts) includes specific shared Kotlin source names. | Add only the Android-free backend, protocol projection and test sources to the appropriate shared build inputs. Check both builds own each file once. Never include Android login UI, Context or device vault code through a directory wildcard. |

Use existing queue and model fixtures first. Add an upgrade fixture with a pending native item and an ACP item sharing the same peer name. Reopen in another window, remove one profile, restore the previous revision and prove the other item's target and generation never change.

## Host matrix

| Target | Execution and limits |
| --- | --- |
| Android app environment | Kotlin owns app lifecycle, vault, picked files, notifications and OS prompts. Local execution requires an ABI-compatible approved runtime and accessible project. Do not assume a downloaded desktop executable is runnable. Keep ARM64 and separate x86_64 packaging evidence. |
| 32-bit remote-only phone | Browse and edit safe metadata and use lightweight Link where supported. No local full runtime prerequisite. Show host choice for unsupported local targets. |
| Termux | Resolve its own distribution, user space, PATH, storage grants and executable ABI. A generic Linux binary may require a different loader. Verify Node, Python, uv and CLI location inside that environment. |
| Linux chroot | Bind root and mount mappings, architecture, libc, user and private home in that environment. Avoid two bridge owners for the same profile. No host paths leaking through a mount assumption. |
| macOS, Windows, Linux desktop | Use target binary and private local transport. Handle OS signing or quarantine prompts, Windows Unicode, volumes, file locks and command launch, Linux executable bits and loader differences. No extra desktop WebView. |
| Phone, tablet or desktop viewing a linked host | Execution, prompt history, grant enforcement, tools and authoritative file state remain on the selected host. An attached viewer only receives its authorized pages. Pairing alone grants no launch. |
| Headless Linux | Go only. Operator provisions profiles, packages, account and allowed workspaces. An approved companion may answer a scoped interactive decision. Otherwise withhold the capability or stop with a clear reason. Never open a public agent listener. |
| Link-only process | No local ACP execution, agent installs or package probes. Keep lightweight operation and direct chat paths intact. |

### Identity and durable state

- **Profile** · immutable profile ID, monotonically increasing revision, source ID plus release, validated launch settings, owner and secret handles. A clone gets a new ID and no grants. A rename never rekeys an old chat.
- **Binding** · installation, environment, connection profile, workspace identity, account scope, agent profile ID and revision, executable fingerprint, protocol, local session ID and peer ID. Pin effective launch and grant revisions. Persist native IDs as opaque data. Do not use them as paths. Distinguish unknown identity and deliberate no-auth.
- **Connection** · a process generation, actor, lease, capabilities, RPC tables and ordered event counter. Reconnect to a surviving owner differs from restarting the executable. The latter needs new capability evidence and a real native restore.
- **Turn** · app submission ID, payload digest, queue owner, optional v2 insertion key, RPC generation/ID, peer message ID, activity epoch, decision references and outcome. A visible thread can refer to multiple immutable bindings. Never mutate old transcripts when switching.
- **Storage** · Kotlin owns local view state, drafts and pending queue. Go owns private execution receipts, delivery uncertainty, snapshots and bounded replay. Peer owns native continuation. Protect backups and caches per owner. Use transactional migrations with a single writer, schema refusal on old binaries and stored recovery version. Never copy a live database between hosts. Clean unreferenced artifacts only after confirming all receipts and retention rules.

Proposed internal service groups are **inspect** (capabilities, host, version), **profile** (review, save, activate), **install** (preview, stage, commit, revert), **session** (open, restore, list, rename, close, delete), **turn** (submit, stop, inspect), **observe** (attach, snapshot, changes, detail), **decision** (pending, answer, expire) and **assignment** (start, wait, report, interrupt). Use typed operations with protocol revision, trusted actor, target, expected generation, stable operation ID and payload revision. Return applied, denied, stale, unsupported, pending or uncertain with a safe reason and recovery action. Resolve actor and grants at the receiver. No arbitrary executable RPC from a remote viewer.

## Submission and event examples

The following names describe the internal contract. They are independent of ACP method names.

| Operation | Minimum input | Durable result or visible event |
| --- | --- | --- |
| Review launch | Target binding, profile revision, caller, required features | Safe resolved preview, trust changes, blockers and expiring review reference |
| Open or restore | Reviewed reference, expected owner, native restore mode and disclosure | Stable app conversation, verified native mapping, actual selected dialect and options |
| Submit | Conversation, generation, client submission ID, immutable content references | One receipt for that payload. Separate queued, written, peer-inserted if known, ended and uncertain states |
| Observe | Binding, grant and last applied sequence | Generation, page, next position and explicit gap or bounded snapshot boundary |
| Decide | Ticket, exact choice, generation, review revision and reviewer | Accepted once, stale, expired, withdrawn or already answered. No reusable permission token in model output |
| Stop | Conversation, scope, current epoch or item, request ID | Stop requested, then observed outcome or review required |
| Get result | Assignment and return grant | Filtered outcome and allowed references. No access by another root or by guessing a peer ID |

**Worked race** · A user queues A then B. The host journals A, its v2 agent sends a user update and finishes before the insertion response, and the phone disconnects. The host keeps the outcome keyed to that session epoch and later records the insertion ID if received. On reconnect, apply the original queue receipt and outcome once in the correct order. If insertion remains uncertain, show A for review and keep B paused. If both are established and no independent gate remains, allow B exactly once. Now repeat with the phone submitting Stop while the insertion is pending. The original queue stays paused until the user's stop policy is resolved. Receiving the late acknowledgment must not release B.

## Failure boundaries

| Moment | Owner and action | Evidence required |
| --- | --- | --- |
| Before send | Kotlin reserves the exact queue item. Go validates binding, budget and revision, records intent, then performs the write. | Same nonce and same digest returns a receipt. Changed payload with same nonce conflicts. |
| Bridge receives the item | Hand off only to a durable, single-consumer host record. Distinguish that receipt from peer acceptance. Without durable takeover retain the queue reservation. | Map `accepted()` to positive durable ownership evidence. `defer()` only where non-dispatch is known. `rejected()` maps to UNCONFIRMED in the current app. No second writer. |
| Connection lost after send | Inspect the original receipt, effect journal and peer history. Stop automatic redelivery. | v1 response or independent evidence, v2 insertion receipt, or explicit unresolved status. Matching text, a timeout or a new socket is insufficient. |
| Foreground ends | Commit one outcome per epoch, update queue gate separately from background tasks and send one completion notification. | Version-specific [terminal rules](PROTOCOL.md). No new grant, synthesis or success on replay. |
| Viewer reconnects | Authenticate, recover writer or observer role and replay changes after its last applied sequence. On missing range or owner restart fetch a snapshot with a high-water mark and apply subsequent events once. | Snapshot includes active state, decisions, jobs and unsettled operations. Never infer a live approval from history. |
| Grant withdrawn, profile changed or host offline | Stop new work, fence late requests, withdraw services, expire decisions, inspect effects and request cancellation where supported. | Reconcile through the original host. Preserve drafts. Explicitly rebind only future work. |

One serialized state owner per live session. Use bounded queues with reserved capacity for cancellation and decisions. Coalesce screen redraws and contiguous deltas only after establishing order. Stream or spool large media into private, quota-limited, owner-bound artifacts. Retain positions and expiry. Never silently drop a decision, chunk required for reconstruction or terminal event. On overload pause admission, resnapshot or interrupt safely and expose the gap.

Keep connection sharing off by default across profiles. Allow a measured opt-in only for compatible account, environment, trust, program, arguments, dialect and policy when the agent supports independent sessions. Preserve per-session scopes and separate writers. Idle reclamation checks pending work, suspended approvals, child activity, background jobs and resume evidence first. Do not keep a wake lock for a dormant profile.

## Tool and execution authority

Use the [v1 trust model](https://agentclientprotocol.com/protocol/v1/security) and [v2 guidance](https://agentclientprotocol.com/protocol/v2/security). An agent executable or package can act with ambient OS authority even if the ACP client withholds file access. Label external execution explicitly. Offer an isolated host, restricted account or reviewed sandbox where available. A strict policy requiring enforceable containment must refuse an opaque host. Never describe tool-choice dialogs as a sandbox.

**File service** · Use [v1 text callbacks](https://agentclientprotocol.com/protocol/v1/file-system) only for approved roots. Resolve platform path aliases, volume boundaries, case folding, symlinks, junctions, network shares and parent traversal using host-safe handles. Never trust a string prefix. Detect an unsaved editor revision before reading or replacing. Show which copy the agent sees. Use a broker for Android content URIs only with durable permission and a safe path mapping. Otherwise offer an explicit exported copy with return diff. Preserve encoding, line endings and metadata or refuse when uncertain. Bound text by bytes and lines, report unsupported binary/range cases honestly. Bind create/replace consent to a refreshed revision and diff. Checkpoint first, serialize writes, verify and release locks. A timeout after a change requires inspection, never blind rollback. Treat repository hooks, configuration and secret paths as higher-risk destinations.

**Terminal service** · For [v1](https://agentclientprotocol.com/protocol/v1/terminals) require a live session, host-approved command, argument vector, environment and cwd. Keep shell interpretation explicit. Review privilege and egress separately. Start a supervised process tree with bounded concurrent jobs, output and runtime. Trim oldest output on valid character boundaries. Wait, kill and release remain separate. On failure inventory possible remaining processes and retain the job identity. For [v2](https://agentclientprotocol.com/protocol/v2/tool-calls) render isolated output only. Do not send input, follow terminal hyperlinks, alter the clipboard or execute control sequences. Verify output and process status after an item cancel.

**MCP** · Reuse the existing app catalog and owner policies. Build the complete reviewed set on each session setup and restoration. Unique names, absolute stdio commands, no shell concatenation. v1 stdio omits type and supplies args and env arrays, HTTP or SSE supplies headers. v2 uses explicit type, allows omitted empty arrays and requires advertised stdio or HTTP. A desktop localhost service is not automatically reachable from another host. Prefer short-lived, narrowly scoped service grants. Explain what credentials a foreign process can see before transfer. Keep provider credentials, device admin, Teams identity, Jarvis identity and agent coordination grants separate. A server configured by the peer may be outside app control. Distinguish offered, selected, transmitted, observed and revoked. Revoke underlying service access even if an agent cannot refresh in place.

**Remote operations** · Bind directional grants to the verified installation and live channel, operation, account, workspace and expiry. Separate observation, attachment contents, launch, input, credential use, file edit, command, decision, cancellation, export and administrative permissions. Do not let a tool approve its own escalation. Bind pending answers to one authenticated reviewer, ticket, target, digest and deadline. Preserve reverse-callback restrictions and headless policy. Limit replay by owner, rate and bytes. Disconnect a revoked viewer without restarting the task elsewhere.

<a id="alignment"></a>

## App alignment

| ACP work | Existing roadmap interfaces and constraints |
| --- | --- |
| ACP00–05 | [04 identities](../multiplatform_guide/04.md), [08 session and queue](../multiplatform_guide/08.md), [10 Codex pattern](../multiplatform_guide/10.md), [21 local bridge](../multiplatform_guide/21.md). Use attach mode until standalone startup is ready. |
| ACP06–11, 21 | [21a ownership](../multiplatform_guide/21a.md), [23 accounts](../multiplatform_guide/23.md), [24 search and guides](../multiplatform_guide/24.md). Until shared availability lands carry an explicit owner and platform table. |
| ACP12–17 | [12 feed](../multiplatform_guide/12.md), [14 composer](../multiplatform_guide/14.md), [25 MCP](../multiplatform_guide/25.md), [27 files](../multiplatform_guide/27.md), [29 checkpoints](../multiplatform_guide/29.md), [30 terminal](../multiplatform_guide/30.md), [32 memory](../multiplatform_guide/32.md). |
| ACP18 | [DL06 grants](../device_link_guide/DL06.md), [DL08 headless](../device_link_guide/DL08.md), [DL09 routes](../device_link_guide/DL09.md), [22 linked sessions](../multiplatform_guide/22.md), [DL18 handoff](../device_link_guide/DL18.md), [DL19 jobs](../device_link_guide/DL19.md). Require real named operations before advertising. |
| ACP19–23 | [33 Teams](../multiplatform_guide/33.md), [34 Jarvis](../multiplatform_guide/34.md), [35 Private Space](../multiplatform_guide/35.md), [37 lifecycle](../multiplatform_guide/37.md), [phone evidence](../multiplatform_guide/ANDROID.md) and [release](../multiplatform_guide/RELEASE.md). |

Coordinate overlapping changes with the existing phase owners. Implement once and reference the same evidence wherever it applies. A missing platform feature can be exercised with a fixture, but the corresponding live claim stays pending.

## ACP01 implementation audit

The six legacy enum names and ordinals are unchanged. ACP is appended. The native onboarding, preferences, environment inheritance, memory, plugin setup, updates, native settings search entries, Jarvis configuration and team membership selectors enumerate only built-ins. The generic ACP discriminator is valid for an attributed record, but cannot choose a program or inherit a native account. Raw ACP launch links and notification replies remain unavailable pending a verified binding and the service implementation. Normal chat routes never receive a raw external session ID.

The shared [identity index](../../app/src/main/java/ai/antigem/data/agent/acp/AcpIdentityStore.kt) uses a separate private directory. Absence is the pre-ACP state. First use creates a new index only on mutation. There is no legacy rewrite. Open it on the storage dispatcher when the user opts in and share the writer. Persist immutable target facts, a profile revision and the local ID. Child associations are scoped by root. The native peer's handle is opaque. A profile rename preserves queued work. Disable, re-enable or changing the target fences prior work. A clone is disabled and has a new identity. [Discovery](../../app/src/main/java/ai/antigem/data/agent/acp/AcpIdentity.kt) receives host facts and never starts a connection. Dispatch must repeat those checks on live host authority.

| Existing surface | Integration rule |
| --- | --- |
| Android queue and desktop journal | Use the binding's assigned application chat ID and pinned profile revision. No native-ID rekey, Codex steering, release on sidebar idle or cross-account fallback. Keep real ACP queue files separate when enabling persisted sending so a downgraded native reader never sees an unknown enum in its index. |
| Navigation, history, pins, badges and search | Key by the application ID. Unknown ACP bindings stay unavailable. A saved record can be shown read-only with a missing-profile reason. A real profile is required for action. |
| Checkpoints, drafts and media | Preserve existing message and attachment IDs when the session gains its peer handle. Scope checkpoint lookup to the original owner before using a stored reference. |
| Accounts, backups and downgrade | A confirmed no-login agent has a separate desktop account type. Never copy a live writer or credential into another profile. Back up closed indices separately. Unsupported schemas fail before mutation. Restore a compatible snapshot into a different directory. |
| Android and desktop builds | The desktop build enumerates only shared Kotlin files. The Android build exercises the existing guide and string generators. No ACP screen, generated Settings entry or account prompt is activated in this phase. |

An opt-in profile discovery or binding API by itself cannot establish a running session. The first user-facing path and its instructions belong with the actual connected backend.

## ACP03 host service

The bridge owns an on-demand [local service](../../agy_ide_bridge/pkg/acp/service.go). The configured bind address and socket peer must both be loopback. The existing framed-header middleware authenticates the application. Browser-origin requests, proxy forwarding headers, query parameters, unrecognized input fields, public binds, Link-only and headless roles cannot use this service. It bypasses generic request and response logging and adds no second listener. Authentication trusts the local bridge principal. The same OS user and any software with the bridge credential are part of the trust boundary.

Use POST under `/api/acp/` with a JSON object carrying `contract: 1`. Inspection is inert. The ACP03 path is the packaged example with no inherited environment. User profiles go through separate operations below.

| Operation | Input and result |
| --- | --- |
| inspect | Returns versions and the built-in profile. No process or database is opened. |
| review | Give a stable application chat ID. The host determines executable and workspace. Show the returned launch details and expiry. |
| start | Pass the single-use review ID and a trusted affirmative choice. Returns the selected dialect and a private viewer handle. |
| heartbeat, detach | Use the exact viewer handle. Detach drops that lease only. |
| attach | Authenticate with the original run binding. Returns a fresh viewer lease. |
| snapshot, events | Use the viewer, plus the generation and last applied sequence in after for events. Reconcile a gap from the snapshot. History does not restore a grant. |
| stop | End the owned process. Wait for the result and inspect any unconfirmed effect. |

Never store a viewer handle in the transcript, a URL, a model tool response or support records. The private journal retains hashed scope, intent and settlement independently of an agent response. A process crash can leave a durable hold. Do not delete a hold or retry under a fresh ID without reconciling the original process and effects. The example intentionally has no project file service. A real executable can act under its OS identity, including while detached. Process groups are lifecycle controls, not isolation. On Windows the existing tree termination helper needs the original live parent. A daemon that escapes its group or a reused process ID requires separate host containment and evidence.

## ACP07 profile checks

The application stores private drafts and the last ten revisions independently from chat ownership. A clone receives a fresh identity. Saving, importing or restoring a document cannot grant process execution. Unknown data remains editable in the versioned document. [The host resolver](../../agy_ide_bridge/pkg/acp/profile.go) understands only its typed fields. A private agent process can still use its ordinary OS access, including access to files and networking. Local framed-header authentication trusts the bearer to review and authorize a binary on the host.

| Operation | Authority and lifetime |
| --- | --- |
| profile_preflight | Resolves the selected document, revision, project, one-time inputs and overrides. Checks available paths and permissions without invoking programs. Returns a public report, masked environment and a fingerprint only when complete. |
| profile_secret | An explicit bind or remove updates a session-only slot keyed to the profile, account and alias on the selected bridge. It revokes pending approvals. No secret read API exists. |
| profile_review | Requires the current preflight fingerprint. Checks the actual executable, digest, workspace and source settings. Admission is limited to initialization. |
| profile_test | Requires the same settings and fingerprint, a single-use inspection and fresh affirmative approval. Stops after initialization. No session, tool calls, login request or prompt is initiated by AntiGem. |
| profile_invalidate | Drops outstanding host reviews for the profile. Editing in another window also fences the local approval against a freshly loaded revision before submission. |

The document may include `registry`, `template`, root fields, project-path keyed `presets` and `session`. The final one-run layer is never serialized into the saved profile. Arrays replace, with optional `prependArgs`, `appendArgs` and zero-based `replaceArgs` in that order. Environment operations are mutually exclusive within a layer. Secret references are destinations only. The illustration is never passed to a shell. Raw profile fields and variable slots are for public data. Detection of probable credentials is a guardrail and cannot recognize arbitrary secrets.

A test enforces startup and initialization limits under the local request ceiling and accepts callback and call bounds. Other timeouts, policy choices, optional configuration path, model choices and options are stored as requested settings for their owning runtime stages. They do not add protocol capabilities or edit external configuration files. No account or package is acquired by a test.

## ACP14 file boundaries

The host advertises each v1 text callback independently for a reviewed profile. The active writer inspects and approves one ticket at a time, even when several requests are visible. A file answer requires the original actor, connection, viewer lease, callback, proof, project, permitted roots, expiry, editor revision, disk revision and preview. Profile policies apply to the client service only. They cannot constrain an external program's own filesystem access.

- [File service](../../agy_ide_bridge/pkg/acp/file_service.go) resolves an approved root on the execution host. A live child's cwd and directories can narrow that set. Announcing a wider path never grants it. File operations check the project and additional roots again at use. Unmapped content URIs remain outside the service. Android users can export a separate project copy and inspect changes before importing. [Android editor](../../app/src/main/java/ai/antigem/data/agent/acp/AcpEditors.kt) can share an explicitly selected unsaved buffer with the original local bridge. A conflicting or modified tab blocks replacement. Desktop checks saved files on the host.
- [Text handling](../../agy_ide_bridge/pkg/acp/textfile.go) uses regular UTF-8 files up to 256 KiB, bounded ranges of at most 20,000 lines, a one-based start and a line count. The transport can further restrict encoded requests. Existing uniform line endings and a UTF-8 signature are preserved. Reject links, noncanonical paths, unsafe metadata, missing parents and protected secrets or execution controls. Allowed script and configuration changes need additional confirmation. [The reviewer](../../app/src/main/java/ai/antigem/ui/chat/AcpFileUi.kt) shows paged changes, original and proposed contents with escaped control characters.
- Checkpoints are private, owner-scoped before-images. Invoking repository hooks or making a repository-wide backup would exceed a single-file grant. Each reviewed path has one latest record. The store limits entries and bytes. The key includes the host installation, actor, profile, reported account context, program digest, project and approved directory identities. A new chat with the same principal can inspect that exact path. New chat IDs alone cannot confer access. Neither raw contents nor checkpoint payloads are in service receipts.
- A per-path lock serializes service writers. Stage in the verified parent, sync the intent, validate the revision again and perform a same-directory replacement or non-overwriting create. Verify the resulting bytes. A known pre-effect conflict restores the previous record. On an interrupted completion compare the disk to both hashes. Unknown outcomes stay blocked for inspection. Restore requires a fresh review. A file created by a request can be removed only if the reviewed contents still match. Withdrawing a service cancels its tickets. Re-enabling it requires a newly reviewed session.
- External programs can write between filesystem calls without using the service's locks. Atomic replacement and revision checks reduce that window and preserve the reviewed before-image. Use an isolated project when untrusted processes have write access. Native runtime behavior for permissions, mounted filesystems, metadata and locks needs per-host confirmation. The v2 dialect has no v1 file callbacks.

## ACP15 terminal ownership

The [v1 terminal service](../../agy_ide_bridge/pkg/acp/terminal_service.go) is available to approved profiles with the terminal policy and a host supervision implementation. Browser and private terminal login are separate. The [process owner](../../agy_ide_bridge/pkg/acp/terminal.go) uses a reviewed executable, separate argument vector, explicit environment and an approved execution directory. A host allowlist supplies the base environment. The agent's own profile secrets are never copied into the command. Obvious credential and loader overrides and direct privilege helpers are refused. Explicit programs, scripts and shells may still do anything permitted to the OS principal. Review host and network risks independently. Use an isolated account for untrusted work.

- Up to six live or unreleased handles per connection. Default retained output is 1 MiB per job. A smaller requested byte cap, including zero, is honored. An encoded packet may need a shorter tail to fit transport limits. Newer bytes replace older ones on whole UTF-8 boundaries. Both output streams share one pipe. The 30-minute limit is shortened by a smaller configured total timeout.
- The connection lock protects handle lookup, the session ID and exactly one response. Jobs have independent lifetime, output buffers and completion channels. Stopping a wait cannot kill its process. Killing a command preserves its handle. Releasing stops the command and removes the agent handle immediately. Up to eight released tails remain available to the operator for this live connection. Withdrawing the group also cancels pending launches. Viewer detach leaves commands owned by the host. Losing the agent connection ends them.
- On Unix each process runs in a separate group. Windows uses a new suspended process and requires a kill-on-close Job Object before resuming it. A failed attachment cannot fall back to unsupervised launch. Groups cannot contain a process that intentionally escapes. A host crash may leave running processes. Private receipts retain IDs, PID, time and observed state, excluding command text, output and environment. Historical PIDs are never accepted by a stop operation. Unsettled launches require independent host inspection.
- For [v2 cancellable items](../../agy_ide_bridge/pkg/acp/items.go), use a fresh token scoped to session, item kind, item ID and the current advertised marker. An omitted patch retains support, null or another object without the marker clears it. Final status and accepted cancellation prevent another send. The client does not count acknowledgment as exit. The shared panel handles plain output, dimension changes, tool references and background activity without a writable terminal or interactive escape handling.

## ACP16 reviewed MCP connections

[ACP v1 setup](https://agentclientprotocol.com/protocol/v1/session-setup) and [v2 setup](https://agentclientprotocol.com/protocol/v2/session-setup) negotiate the server list independently. A grant applies to one reviewed program, host, account epoch, profile, project and connection. Creation and restoration both require the full chosen list when the profile opts in. A review can explicitly choose zero servers. Closing a pending selection stops its process. The profile stores the opt-in and independent tool policies, never a reusable service grant.

1. The host uses [the app's existing merged MCP configuration](../../agy_ide_bridge/pkg/config/mcp.go) and an optional one-session JSON object. Session declarations cannot replace existing names. Preserve disabled entries and excluded tools. Detect missing programs and incompatible transports. For credential fields supply a dedicated temporary value after selection. Known private keys and credential patterns never reuse a saved value. Plain arguments and ordinary fields must be public. Pattern detection cannot recognize every secret.
2. The [declaration reviewer](../../agy_ide_bridge/pkg/acp/mcp_specs.go) resolves the command and directory on the execution host. Network checks pin an address and verify reachability, plus TLS for HTTPS. Plain HTTP requires loopback. No redirects, ambient proxy, cookies or app administration credentials. Before approval the client sees launch impact and a masked connection preview. The agent receives the name and a short-lived credential to the matching adapter. Session setup cannot silently omit an approved server. No check claims that peer-side connection will succeed.
3. The [per-service adapter](../../agy_ide_bridge/pkg/acp/mcp_transport.go) uses the existing full loopback bridge. It has its own authenticated endpoint outside CORS and request recording. No new port or Device Link operation. For stdio the peer starts the bridge's isolated MCP entry point. v1 uses the implicit stdio form with both arrays. v2 requires explicit transport markers. HTTP uses the streamable interface. The legacy SSE adapter is v1 only.
4. [MCP initialization](https://modelcontextprotocol.io/specification/2025-11-25/basic/lifecycle), [transport](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports) and [tool operations](https://modelcontextprotocol.io/specification/2025-11-25/server/tools) are the supported interface. The broker negotiates the 2025-11-25, 2025-06-18, 2025-03-26 and 2024-11-05 protocol revisions for this subset. It uses bounded JSON-RPC frames, no server-initiated calls, no sampling, no automatic tool execution on discovery and no retry of interrupted calls. The upstream tool list is checked against app exclusions and optional per-session restrictions. Known delegation entry points are withheld. An arbitrary external executable or opaque server may still perform other work under its OS or service identity.
5. The [app tools](../../agy_ide_bridge/pkg/acp/mcp_app.go) expose session status, reviewed text reads, reviewed text writes and reviewed command execution under distinct service identities. An MCP effect uses a separate local answer channel. No fabricated ACP requests or v1 responses go to v2. No general agent, Teams, Jarvis, browser, secret or device administration capability is inherited.
6. A grant lasts 1–120 minutes. A 2-minute preview has one use. Revoke one service without changing unrelated config. Server edits invalidate grants at use and idle checks. Account changes, project loss, host stop and session close cancel their affected services. The status panel distinguishes declarations, initialization, filtered tool inventory, calls observed to complete, partial access, failures and withdrawal. Historical session data cannot reactivate a service.

The bridge limits a review to 16 servers. It accepts up to 32 temporary definitions and 256 host entries. Individual upstream connections provide at most 256 tools in 16 pages and a 1 MiB inventory, with 2 MiB message limits. Excessive data fails closed or reports partial exposure. A server requiring a proprietary transport, unrestricted bidirectional RPC, client sampling, dynamic tools after initialization or interactive authorization needs a compatible adapter. Approving another session replaces the selection. Never forward the ordinary bridge security header to an agent.
