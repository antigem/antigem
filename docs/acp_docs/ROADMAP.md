# ACP delivery roadmap

[Overview](README.md) · [Phase ledger](PROGRESS.md) · [Design boundaries](ARCHITECTURE.md) · [Test matrix](ACCEPTANCE.md)

Use the numeric order for a single implementation effort. Dependency lists identify required inputs, with all numbers in the ACP namespace. External dependencies for actual hosts and consumers are in the [app alignment table](ARCHITECTURE.md#alignment). A test double permits source work while the corresponding live exit stays open. Earlier stages are internal slices until their full behavior is qualified. No optional callback is advertised early.

| Milestone | First useful result |
| --- | --- |
| [A · ACP00–05](#acp00) | Same app chat with either scripted version, real process boundaries and explicit stop |
| [B · ACP06–11](#acp06) | An unlisted or catalog agent, chosen account, editable launch and dynamic controls |
| [C · ACP12–17](#acp12) | A complete coding session with visible tools, approvals, files, terminals and children |
| [D · ACP18–23](#acp18) | Remote use, app-wide reuse, repair, measured compatibility and release readiness |

<a id="exit"></a>

## Exit review for every phase

Use `.1–.3` for source and deliverables, `.T` for the named scenario plus [applicable regressions](ACCEPTANCE.md#common), and `.E` for acceptance. Record exact passing and failing checks, affected files, test data class, versions, outstanding platforms and the next action. Exercise recovery against disposable fixtures. Keep the phase open for required checks that were skipped, blocked or never run. Reopen dependent claims after regressions. Do not treat this document as permission for tests, installs, live calls or publishing. Follow [app rules](../../AGENTS.md).

## A · Foundation and both versions

<a id="acp00"></a>

### ACP00 · Freeze the compatibility contract

Start here · [Design](PROTOCOL.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp00)

- [x] **ACP00.1** Inventory the two tagged baseline schemas and the separate experimental feeds. Record file hashes, upstream changes, prose rules, direction, capability paths, fields, variants, errors and negotiation examples. Define a row per obligation with an owner and fixture ID.
- [x] **ACP00.2** Qualify the [approved stable Go upgrade](INVENTORY.md#go) against the unchanged bridge. Evaluate Ironpark first, then compare the [other candidates](INVENTORY.md#sdk) including generated types and a small owned transport. Read dependency licenses, inspect number and unknown-field handling, cancellation, bounded decoding, weight and maintenance. Prove both codecs can coexist. Record a choice with fallback.
- [x] **ACP00.3** Build a local two-way scripted agent harness with an injected clock, synthetic vault and isolated workspace. Capture a baseline of package size, idle work and native chat behavior. Agree display, retention and command-execution boundaries.
- [x] **ACP00.T** T00 · Record the compiler-only comparison separately from SDK and bridge changes. Feed a minimal and full schema, then add one nested field, enum, method and changed default. Inventory flags all changes and leaves implementation coverage open. Offline fixtures cannot launch arbitrary packages.
- [x] **ACP00.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Keep candidate dependencies isolated and production registration off.

<a id="acp01"></a>

### ACP01 · Preserve identities and existing chats

After ACP00 · [Design](ARCHITECTURE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp01)

- [x] **ACP01.1** Audit AgentKind, Conversation, SessionOwner, pickers, defaults, queue keys, search, deep links, history, backups, generated resources and all exhaustive branches. Define a generic ACP family with immutable profile IDs and independent revision IDs. Review the [specific migration risks](ARCHITECTURE.md#migration) before changing the queue or notifying a viewer.
- [x] **ACP01.2** Bind the host installation, runtime, profile, account scope, authorized project and session separately from display names. Introduce a versioned store, reversible migration, missing-profile placeholder and single-writer fencing.
- [x] **ACP01.3** Wire opt-in discovery of app capabilities into shared Kotlin. Leave Android startup, existing native routes and offline Local unchanged. Verify old desktop and Android owners can coexist.
- [x] **ACP01.T** T01 · Read legacy fixtures before and after upgrade. Rename, duplicate, disable and remove two identically named profiles with colliding peer session IDs. Restore drafts, checkpoints and queue ownership after restart and downgrade using a backup.
- [x] **ACP01.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disable new admissions. Preserve unknown conversations read-only and restore the old store from a separate compatible copy.

<a id="acp02"></a>

### ACP02 · Build the duplex connection

After ACP00–01 · [Design](PROTOCOL.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp02)

- [x] **ACP02.1** Implement bounded stdio readers, a serialized writer and independently serviced inbound calls in the Go bridge. Negotiate each version with its own codec. Keep version-specific fields out of business logic.
- [x] **ACP02.2** Track outstanding IDs by generation and direction. Enforce framing, deadlines, error mapping, cancellation, shutdown, one response and safe extension handling. Drain stderr separately with redaction and limits.
- [x] **ACP02.3** Introduce versioned internal commands, ordered events, targeted replies and a cursor-based snapshot boundary. Instrument queues and backpressure before connecting real agents.
- [x] **ACP02.T** T02 · Split and join frames, interleave calls with a pending prompt, inject malformed JSON, invalid IDs, duplicate responses, unsupported versions, pre-init traffic, delayed replies and stdout pollution. Confirm bounded memory and no deadlock.
- [x] **ACP02.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disconnect only the faulty generation. Preserve private failure category and undetermined sends.

<a id="acp03"></a>

### ACP03 · Own subprocesses on the execution host

After ACP02 · [Design](ARCHITECTURE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp03)

- [x] **ACP03.1** Create the proposed pkg/acp manager inside agy_ide_bridge. Integrate host mode, executable review, runtime probes, canonical directories, environment construction, stdio, process tree cleanup and cancellation. Start with a fixed fixture executable.
- [x] **ACP03.2** Add bounded admission, attachment leases, heartbeat and owner shutdown behavior. Keep viewer detach distinct from stopping a process. Journal accepted commands and unsettled effects around dispatch.
- [x] **ACP03.3** Expose a private local service with authenticated caller grants. Refuse privileged work in Link-only mode. Treat full external process trust as a separate user choice.
- [x] **ACP03.T** T03 · Race two launches, swap a reviewed executable, revoke a workspace, close a viewer, force EOF, ignore graceful shutdown, leave a descendant and interrupt a send. Confirm no leaked processes in supported containment modes and no second owner.
- [x] **ACP03.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Close admission, terminate only confirmed owned processes and retain uncertain effects for inspection.

<a id="acp04"></a>

### ACP04 · First complete v1 chat

After ACP03 · [Design](EXPERIENCE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp04)

- [x] **ACP04.1** Connect a shared Kotlin ACP backend to an opt-in fixture profile on Android and desktop. Use real picker, composer, queue, streaming, one-use approval and stop paths. No Rust model, API key, network or installation is needed for this fixture.
- [x] **ACP04.2** Implement v1 initialization, session/new, session/prompt, public text updates, tool activity, session/request_permission and cancellation. Advertise only implemented callbacks. Give one prompt one durable submission identity.
- [x] **ACP04.3** Show the final stop reason, interrupted states and read-only saved history. Propagate an explicit backend unavailable reason without changing agents.
- [x] **ACP04.T** T04 · Ask, deny, allow once, cancel with a live approval, reconnect and reopen a transcript in a fixture. Exactly one user line, one effect for the approval and one terminal outcome. Repeat native chat regressions with ACP disabled.
- [x] **ACP04.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Hide the test entry, preserve transcripts and restore the previous picker selection.

<a id="acp05"></a>

### ACP05 · Run v2 Preview beside v1

After ACP04 · [Design](PROTOCOL.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp05)

- [x] **ACP05.1** Add explicit preview opt-in and version policy per profile. Handle negotiation down to v1, missing callback negotiation, strict pins and unknown future versions. Never guess a dialect from a packet.
- [x] **ACP05.2** Implement v2 message identity, acceptance, activity epochs, command completion, work initiated by the agent, background items, held prompts, interruption, requests and cancellation. Keep the same typed app interface.
- [x] **ACP05.3** Support the session group baseline including minimal child registration, attribution, message routing and restrictions even before the dedicated view in ACP17. Accept only safe actions while richer rendering is pending. Separate protocol support from experimental additions. Hold back rollout if a required surface is incomplete.
- [x] **ACP05.T** T05 · Run the same chat with v1 and v2 side by side. Reverse message and response order, end work before acknowledgment, repeat idle, cancel held prompts, fail after acceptance and keep background work running. Verify no premature queue release or duplicate child report.
- [x] **ACP05.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disable new preview connections. Keep affected history and identity. Require a new reviewed launch for any v1 fallback.

## B · Discovery to first personalized session

<a id="acp06"></a>

### ACP06 · Browse the whole catalog

After ACP01, 04–05 · [Design](PROFILES.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp06)

- [x] **ACP06.1** Add a provider-neutral catalog with the public index, saved snapshots, optional explicit custom sources, manual entry and offline search. Separate registry version, agent release and ACP protocol.
- [x] **ACP06.2** Normalize package choices, aliases, adapter requirements and host support. Preserve all IDs, show incompatible entries with explanations, quarantine invalid rows and retain the last good index.
- [x] **ACP06.3** Add details, filters, comparison, favorites and a compatibility report. Fetch icons safely. Never run discovery content, check credentials or probe the workspace during passive browsing.
- [x] **ACP06.T** T06 · Account for every row of the reviewed snapshot and a generated large future catalog. Inject an unknown distribution, collisions, broken icons, removed releases, offline refresh, duplicate IDs and hostile URLs. Zero agent launches.
- [x] **ACP06.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disable a bad source and restore its previous snapshot. Preserve installed profiles and manual launch data.

<a id="acp07"></a>

### ACP07 · Give users precise profile control

After ACP06 · [Design](PROFILES.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp07)

- [x] **ACP07.1** Build the guided setup and advanced profile editor over a single validated data model. Configure runtime, program, ordered arguments, environment, variables, working directories, model choices, policies, timeouts and secrets.
- [x] **ACP07.2** Resolve layers, references and overrides into a deterministic masked preview. Include platform quoting and environment rules, explicit empty and removed values, source locations, revision diff and change impact.
- [x] **ACP07.3** Implement safe raw editing, templates, clone, import/export, conflict resolution, per-project presets and one-use overrides. Provide a no-execution preflight distinct from Test connection.
- [x] **ACP07.T** T07 · Round-trip the example and edge cases. Resolve two account scopes and projects on each OS, reject cycles and ambiguous keys, test redaction in every view and invalidate stale approvals. Imported profiles remain inactive until reviewed.
- [x] **ACP07.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Restore the previous revision for new sessions. Quarantine corrupt profiles independently and preserve unsaved edits.

<a id="acp08"></a>

### ACP08 · Install, update and repair

After ACP03, 06–07 · [Design](PROFILES.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp08)

- [x] **ACP08.1** Support existing executables and reviewed binary, npx and uvx routes. Identify missing runtimes and choose a compatible host. Separate inspect, acquire, install, authenticate and launch grants.
- [x] **ACP08.2** Stage verified artifacts outside the project, protect extraction and dependency resolution, journal activation and pin a last working version. Refuse automatic execution when trust or platform policy is insufficient.
- [x] **ACP08.3** Implement update diff, opt-in check policy, coexistence for active versions, cancellation, repair, uninstall and data retention choices. Keep unmanaged installations untouched.
- [x] **ACP08.T** T08 · Use synthetic archives and fake package managers. Exercise partial downloads, dependency changes, invalid integrity, traversal, low disk, locked binaries, interrupted activation and rollback while a chat remains active.
- [x] **ACP08.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Revert activation atomically. Keep previous binaries until their leases close. Never delete a user-managed installation.

<a id="acp09"></a>

### ACP09 · Connect accounts and sign in

After ACP03, 05, 07 · [Design](PROTOCOL.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp09)

- [x] **ACP09.1** Implement versioned login, logout, status, account display and status notifications. Handle authentication-free agents and externally provisioned credentials without extracting CLI tokens.
- [x] **ACP09.2** Support separate interactive terminal login, user-approved external browser flows and safe cancellation. Provide an explicit alternative for headless or unsupported environments.
- [x] **ACP09.3** Scope vault handles and launch environment to the account and host. On identity change invalidate cached choices, work permissions and pending sends before reattachment.
- [x] **ACP09.T** T09 · Exercise no-auth, agent login, terminal override, nonzero exit, expired credentials, concurrent logout, status changes, locked vault and wrong-account resume. Verify no automatic re-prompt after an inserted message.
- [x] **ACP09.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Close the affected account binding and revoke only its pending capabilities. Preserve history and independent accounts.

<a id="acp10"></a>

### ACP10 · Restore, list and manage sessions

After ACP04–05, 09 · [Design](PROTOCOL.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp10)

- [x] **ACP10.1** Add paged agent history and independent local history. Support search, rename, close, delete, new chat, v1 load or resume and v2 resume with or without replay. Separate hiding a transcript from deleting agent-side data.
- [x] **ACP10.2** Reconcile provisional IDs, early updates, snapshot generations, position gaps, replayed child state and responses. Maintain one queue consumer, bounded drafts and a recovery path for interrupted sends.
- [x] **ACP10.3** Handle changed project roots, restarted brokers, a lost native session and concurrent viewers. Offer reviewed fresh context when continuation is unavailable.
- [x] **ACP10.T** T10 · Exercise empty and repeated cursors, truncated replay, live updates crossing replay, missing replay marker, expired generation and active deletion. Verify no duplicate message, tool execution or renewed permission.
- [x] **ACP10.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Freeze the binding. Keep the original journal and show a readable transcript until a new proof or explicit new session.

<a id="acp11"></a>

### ACP11 · Adapt controls to each agent

After ACP07, 09–10 · [Design](PROFILES.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp11)

- [x] **ACP11.1** Query supported pre-session options, set reviewed initial values in order, then render the actual session values, grouped selectors, toggles, model, effort, speed, mode and future categories.
- [x] **ACP11.2** Implement version-specific commands, input hints, changes mid-turn, clearing a list, conflicts with local slash commands, option dependencies, ignored defaults, unsupported controls and reconnect refresh.
- [x] **ACP11.3** Wire context sources, system prompt append or override, additional directories and adjustment of future defaults into the disclosure preview. Require fresh review for expanded authority.
- [x] **ACP11.T** T11 · A newly named setting and command work without a code update. Changing model removes a selected effort. Test delayed updates, setup overwrites, empty lists, unsupported override, stale cached values and rejected mandatory choices.
- [x] **ACP11.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Discard speculative values, refresh from the peer and keep the last confirmed session configuration.

## C · Working with an agent

<a id="acp12"></a>

### ACP12 · Render complete working conversations

After ACP10–11 · [Design](EXPERIENCE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp12)

- [x] **ACP12.1** Handle all supported input blocks, attachments, resource references, annotations, public agent output, optional thought displays, mentions, copy, search, history, export and pending attachment recovery.
- [x] **ACP12.2** Render tool changes, plans, costs, context, compaction, notices, diffs and display terminals. Use stable IDs, batched updates and lazy detail. Keep raw data and rendered content isolated.
- [x] **ACP12.3** Implement the full v1/v2 event reducer, unknown-safe rendering, accessible updates and user-selectable verbosity. Share the existing windowed chat feed and platform media path.
- [x] **ACP12.T** T12 · Mix media, duplicate text, interleaved tools, plan replacement, terminal bytes, deletions, budget changes, late updates and unknown types. Scroll while streaming. Prove exact reconstruction, bounded storage and no implicit URI access.
- [x] **ACP12.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Fall back to a safe text transcript with original event positions. Disable only the failing renderer.

<a id="acp13"></a>

### ACP13 · Answer approvals and questions safely

After ACP09, 12 · [Design](EXPERIENCE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp13)

- [x] **ACP13.1** Implement attributed permission decisions, expiring tickets, persistent choice disclosure, caller checks, per-request cancellation and late-answer refusal. Separate app grants from choices managed by the agent.
- [x] **ACP13.2** Implement form and URL elicitation with request- and session-scoped correlation. Support simultaneous questions across child sessions. Keep sensitive sign-in outside chat.
- [x] **ACP13.3** Add pending-decision inbox, screen-off notification, rotation recovery and desktop keyboard navigation. Arrange exactly one authorized winner across multiple viewers.
- [x] **ACP13.T** T13 · Cancel both dialects at each decision boundary. Race two answers, invalidate a modified command, reject forged URLs, stale forms, secret requests and foreign sessions. No second answer or silent allow.
- [x] **ACP13.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disable the affected callback in new negotiations. Resolve live requests conservatively and show unresolved effects.

<a id="acp14"></a>

### ACP14 · Serve scoped v1 file requests

After ACP13 · [Design](ARCHITECTURE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp14)

- [x] **ACP14.1** Implement independent read and write capabilities against a verified execution workspace. Resolve editor buffers, URI bridges, additional roots and child roots explicitly. Refuse unsafe host mappings.
- [x] **ACP14.2** Support text ranges, bounded output, create and replace, encoding and newline review. Bind decisions to revision and exact diff, lock concurrent writes and record checkpoints.
- [x] **ACP14.3** Protect private paths and recheck identity at execution. Reconcile interrupted writes before retry. Keep v2 file access separate through approved tools.
- [x] **ACP14.T** T14 · Cover first and final lines, empty file, unsaved buffer, project switch, symlink change, protected file, missing parent directory, full disk, concurrent edits and a crash after replacement. v2 gets no v1 callback.
- [x] **ACP14.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Withdraw write or read separately. Preserve receipts and recover through reviewed checkpoints.

<a id="acp15"></a>

### ACP15 · Manage terminals and running work

After ACP13–14 · [Design](ARCHITECTURE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp15)

- [x] **ACP15.1** Implement the complete v1 terminal group on capable hosts. Bind commands, argument arrays, environment, cwd, output limits, exit code, signal and cleanup to the requesting session.
- [x] **ACP15.2** Handle concurrent output, wait, kill and release. Track detached jobs and inspect ambiguity after connection loss. Keep interactive login in a separate protected process.
- [x] **ACP15.3** For v2 expose output-only terminals, paused calls and independently advertised item cancellation. Handle terminal resize metadata and process association without turning a display into a writable shell.
- [x] **ACP15.T** T15 · Exercise multibyte boundaries, high output, exit before wait, wait cancellation, release while running, orphaned descendants, control sequences and a display terminal surviving foreground idle.
- [x] **ACP15.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Withhold the v1 terminal group if any required operation cannot be met. Keep outstanding process inspection available.

<a id="acp16"></a>

### ACP16 · Connect approved MCP services

After ACP09, 13–15 · [Design](ARCHITECTURE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp16)

- [x] **ACP16.1** Reuse the app’s server settings and project scope. Offer only explicitly selected declarations compatible with this dialect and reachable on the execution host. Preview exact transfer and launch impact.
- [x] **ACP16.2** Separate stdio, HTTP and legacy v1 SSE. Use narrow identities for app tools. Define opt-in scoped file or command services over MCP where v2 agents request them. Keep file, command and delegation grants distinct. Distinguish declared servers from observed successful calls.
- [x] **ACP16.3** Enforce revocation, peer account boundaries, TTL and recursion controls. Report unreachable, missing transport, unavailable credential, rejected launch and partial tool exposure individually.
- [x] **ACP16.T** T16 · Serve two dummy servers. Decline one, rotate the other, change host and verify no inheritance. Test unreachable loopback, missing tools, duplicate names, revoked identity, wrong dialect and recursive delegation.
- [x] **ACP16.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Remove the specific grant and disconnect sessions that cannot drop it safely. Retain unrelated server settings.

<a id="acp17"></a>

### ACP17 · Show native children and return work

After ACP10, 12–16 · [Design](PROTOCOL.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp17)

- [x] **ACP17.1** Implement announcement, patch, nesting, child work state, cross-session message references, per-child progress, tool display, approvals and allowed cancellation. Preserve provider ownership.
- [x] **ACP17.2** Implement a distinct app-owned assignment and report contract for external callers. Track partial results, unknown effects, permissions, delivery receipts, grouped reports and continuation policy.
- [x] **ACP17.3** Keep one consumer per assignment. Include evidence provenance and optional transcript detail. Never turn replay, a background update or an agent-generated follow-up into a duplicate parent request.
- [x] **ACP17.T** T17 · Nested and opaque children, out-of-order updates, sender mirrors, one background job, interrupted parent, cancelled branch and five simultaneous completions. Verify the correct person sees one legitimate decision and the right parent receives only permitted results.
- [x] **ACP17.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disable new delegation while keeping the original owner, progress, cancellation and undecided work visible.

## D · Reach, proof and rollout

<a id="acp18"></a>

### ACP18 · Operate across devices and headless hosts

After ACP03, 10, 13–17 · [Design](ARCHITECTURE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp18)

- [x] **ACP18.1** Add scoped Device Link operations and feature negotiation to the existing bridge. Resolve workspace and account on the target, respect Link-only, local host and headless roles, maintain private endpoint boundaries.
- [x] **ACP18.2** Bind one writer and multiple approved observers, protect approval routing across windows and devices and recover from cursor loss. Add a host operator path for pending decisions and service withdrawal.
- [x] **ACP18.3** Handle phone-only, desktop-only, attached PC, Termux, chroot and headless combinations. Offer explicit migration to another host through a reviewed handoff. No automatic relocation.
- [x] **ACP18.T** T18 · Disconnect at all effect boundaries, revoke pairing mid-approval, exchange device names, compete for a writer and interrupt a transfer. Prove local-only users incur no new listener or background agent.
- [x] **ACP18.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disable the named operations and release peer leases. Preserve original host authority, unsettled work and local profiles.

<a id="acp19"></a>

### ACP19 · Use ACP everywhere in the app

After ACP17–18 · [Design](EXPERIENCE.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp19)

[Resumed from the PC handoff](PROGRESS.md#resume-acp19) · [Test scope and gaps](EVIDENCE.md#acp19-resumed-on-intel-macos)

- [x] **ACP19.1** Connect direct picker, queues, Teams, Jarvis, widgets, notifications, shortcuts and project actions to the same session service. Keep Local isolated and native account identities intact.
- [x] **ACP19.2** Support selecting a primary, directly addressing a specialist, requesting delegation, reviewed same-thread transfers and return to the original agent. Retain original attributions and queues.
- [x] **ACP19.3** Define the typed service used later by the embedded Rust coordinator and Agent MCP. Exercise it with a local fake caller. Keep native AGY and Codex on their own adapters. Track real Rust and native integration separately.
- [x] **ACP19.T** T19 · Run a manual picker and a delegated assignment with zero parent API requests. Exercise Teams and Jarvis authorizations, an exhausted account, an unavailable original session and return with missing messages only.
- [x] **ACP19.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Disable a consumer separately. Keep the same work owner, unread reports and transcript. Never start a second scheduler.

<a id="acp20"></a>

### ACP20 · Handle extensions and future releases

After ACP02, 05, 11–19 · [Design](PROTOCOL.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp20)

- [x] **ACP20.1** Provide a bounded compatibility inspector, inert data preservation and explicitly reviewed declarative mappings for vendor additions. Audit implementation-specific launch flags separately from negotiated features.
- [x] **ACP20.2** Triage every experimental method, capability, option kind, update and transport. Maintain independent switches and fixtures. Make an unsupported mandatory extension actionable before launch.
- [x] **ACP20.3** Build repeatable schema and prose comparisons, regression playback and promotion criteria. Exercise a synthetic future version, retired extension and new standard capability without modifying existing chat bindings.
- [x] **ACP20.T** T20 · Unknown enums, method collisions, opaque tool input, untrusted manifests, ignored capability, removed option type, v2-only agent and future major. Demonstrate isolation and rollback with no hidden execution.
- [x] **ACP20.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Turn off one extension or preview version. Retain compatible v1 and read-only history.

<a id="acp21"></a>

### ACP21 · Finish daily use and self-service recovery

After ACP06–20 · [Design](RECOVERY.md) · [Evidence](ACCEPTANCE.md) · [Record](PROGRESS.md#acp21)

- [x] **ACP21.1** Complete Settings ownership, search, localized help, generated guide, onboarding, keyboard use, accessibility, privacy controls, storage management and user-friendly explanations of unsupported features.
- [x] **ACP21.2** Add a phase-aware diagnostic view, safe support export and category-specific fixes. Keep read-only inspection separate from a costly or effectful retry. Include release and host compatibility information.
- [ ] **ACP21.3** Connect every proposed repair to a tested reversible action or precise manual instruction. Rerun the guided route with first-time and expert users. Cover app upgrades and narrow screen layouts.
- [ ] **ACP21.T** T21 · Execute the entire repair matrix and verify retained drafts, stale-link refusal, no leaked secrets, screen reader output and recovery without editing configuration files for ordinary cases.
- [ ] **ACP21.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Keep a minimal text status and operator recovery available. Disable unsafe repair actions independently.

<a id="acp22"></a>

### ACP22 · Prove interoperability and performance

After ACP00–21 · [Matrix](ACCEPTANCE.md) · [Registry](INVENTORY.md) · [Record](PROGRESS.md#acp22)

[Local results, reopened defect and live holds](qualification/README.md) · [Pilot design](qualification/USABILITY.md)

- [ ] **ACP22.1** Close the two protocol ledgers against a fresh pinned inventory. Run synthetic, differential and real-agent trials independently. Publish tested combinations, exclusions, observed failures and exact versions.
- [ ] **ACP22.2** Compare physical Android, desktop and headless workloads, low memory, hot and slow links, storage limits, battery, disconnects and existing agent behavior. Count the bridge and external processes separately.
- [ ] **ACP22.3** Run the usability study, classify failures and re-open each affected phase. Keep untested agents visible with clear evidence labels. Do not average away a supported-host failure.
- [ ] **ACP22.T** T22 · Reproduce the release matrix including approval races, negative permissions, long sessions, update rollback and accessibility. An independent reviewer can trace each public claim to evidence.
- [ ] **ACP22.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Withhold the affected combination. Keep a documented fallback and repeat the failed matrix after repair.

<a id="acp23"></a>

### ACP23 · Release, maintain and roll back

After ACP22 · [Release gates](ACCEPTANCE.md) · [Rollback](RECOVERY.md) · [Record](PROGRESS.md#acp23)

[Unsigned source snapshot and target holds](release/README.md) · [Rollback and owner responsibilities](release/OPERATIONS.md)

- [x] **ACP23.1** Freeze the host, profile schema, protocol revisions, build dependencies, privacy notice, licenses and rollout flags. Separate v1 and v2 decisions and package targets.
- [ ] **ACP23.2** Rehearse upgrades from a pre-ACP install, preview changes, agent upgrade, server restart, app downgrade with separate backups and removal. Keep users informed of affected active sessions and accounts.
- [x] **ACP23.3** Define the owner of each regression, upstream review cadence, advisory handling, staged release decision and recovery notice. Repeat after each relevant change. Distribution requires separate authorization.
- [ ] **ACP23.T** T23 · Signed-off release record per target, tested recovery from an interrupted rollout, no unresolved data-loss or permission failures, no unsubstantiated version or compatibility claim.
- [ ] **ACP23.E** Apply the [exit review](#exit), record target-specific evidence and review the recovery below.

**Recovery** — Freeze installation or launch by source, release, transport or host. Retain saved profiles and history. Restore the previous compatible set only after reconciliation.
