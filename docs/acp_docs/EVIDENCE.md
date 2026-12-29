# ACP implementation evidence

[Progress](PROGRESS.md) · [Release gates](ACCEPTANCE.md) · [Offline reproduction](../../scripts/acp/README.md)

<a id="acp00"></a>

## ACP00 · 28 December 2026 · Offline client contract

Base `978514d4` on Linux x86_64. Scope is the bridge compiler, offline contract and fixtures. This phase exposes no agent or app command. Device interaction, package installation and live accounts have independent gates in ACP18 and ACP22–23.

### Inventory

[Locked inputs](../../scripts/acp/lock.json) contain the checksums for the two [reviewed tagged pairs](INVENTORY.md), their experimental counterparts and the derived JSON Lines ledger. Python 3 with `-B` ran `scripts/acp/ledger.py`, `test_ledger.py`, `generate.py --check` and a same-input `--compare scripts/acp/spec`. Four tests passed. The 11,393 structural and prose rows comprise 3,760 v1, 4,460 v2 and 3,173 disabled experimental differences. In each minimal and full schema the synthetic field, enum, method and default changes produced exactly four differences. The baseline tables cover 29 and 22 method names with recipient and notification class, and 19 and 25 named updates respectively. No count is a measure of execution support.

### Compiler and dependency decision

The owner approved the upgrade. Compared the same app version and bridge source in isolated copies. `go test -p=2 -count=1 -json ./...` passed 334 tests including subtests on each baseline, with opt-in `TestPluginLive` and `TestLiveCodexVoiceWS` excluded on every run. Two external services are unnecessary for this offline gate. The final Go suite including the fixture and generated tables passed 339 cases, with those same two exclusions. ACP race tests and vet passed. No production SDK dependency was added.

| Compiler / module | Linux bytes, stripped | Median ready µs | Median RSS KiB |
| --- | ---: | ---: | ---: |
| 1.26.12 / 1.26.12 | 22,958,242 | 10,609 | 23,540 |
| 1.27.5 / 1.26.12 | 23,269,536 | 15,427 | 19,356 |
| 1.27.5 / 1.27.5 | 23,269,536 | 17,998 | 19,344 |

Five alternating launches of each in private Link-only mode, sampled at 250 ms with [idle.py](../../scripts/acp/idle.py). There was competing build work. Ready times overlapped and are unsuitable as a regression threshold. The Linux binary grew by 311,294 bytes before any ACP code was linked. The older binary and module were run separately without touching live stores.

| Standalone probe | Bytes / xz -6 | Median ns / decode | Typical allocated bytes / decode | Observed |
| --- | ---: | ---: | ---: | --- |
| Ironpark 0.10.0 | 6,725,792 / 1,454,228 | 1,136 | 560 | Accepted v1 and v2 examples and retained an unknown update. Includes draft surface and normalization rules. |
| Coder 0.20.0 | 2,670,752 / 943,064 | 910 | 128 | v1 example only. Its baseline method map lacks session/options, session/set_title, auth/status and auth/status_update. |
| Local Go JSON subset | 2,531,488 / 904,076 | 349 | 48 | Decoded both examples with raw preservation of the unknown update. Only the tested fields exist in this probe. |

Five processes per [probe](../../scripts/acp/probe/), each with 10,000 common v1 decodes. All rejected the null stop-reason example. These are unequal amounts of validation and standalone executable sizes. They cannot predict production throughput or app size. Both SDK stdio implementations use scanners (50 MiB and 10 MiB respectively). Ironpark’s stdio read ignores cancellation until the stream is interrupted. The existing bridge already owns process and attachment lifetimes. A second SDK-managed process owner would complicate stop and approval routing.

**Decision** · Generate baseline vocabulary from the exact paired schemas. Use Go 1.27.5 standard JSON types with raw value preservation, bounded framing and app-managed lifetime. Own the validation and update handling for both dialects and retain the independently pinned Ironpark probe as a cross-check and fallback if maintaining the codecs becomes impractical. See [license and toolchain review](INVENTORY.md#sdk). The eligible macOS build floor for this toolchain is 13. No claim of a packaged macOS release.

**Boundaries** · The scripted peer accepts only supplied streams and fixed synthetic exchanges. It has an injected clock, empty temporary project and fake secret map. It never opens a listener, launches a package, approves a real command, requests a real credential or persists output. The peer tests exercise same-ID opposite-direction requests, denial, Unicode fragmentation, unknown slots, duplicate keys, mismatched types, EOF and no project effects. User content stays out of logs. Later callbacks default unavailable until the host can enforce the requested authority.

### Build and recovery observations

Both `:app:buildAgyIdeBridge` and `:app:buildAgyIdeBridgeLinux` passed with `-Pabi=arm64` and `-Pabi=x86_64` offline. The NDK 27.1 API 24 x86_64 candidate originally produced 4 KiB alignment. The x86-only external linker option gave 16 KiB for all four Android LOAD segments. All four ARM64 segments retained 64 KiB. Cross-compiled the static Linux arm64, amd64 and arm builds and the Windows and macOS amd64 and arm64 targets. These are compile results, separate from running on those systems.

An initial archive omitted the shared IPC fixture and a long Go temporary path exceeded the Unix socket limit. Restored the test resources and used short paths for all three comparisons. One interim checkpoint cleanup race failed before the unchanged full reruns passed. The invalid Gradle argument `arm64-v8a` was corrected to the app’s `arm64` selector. No existing assertions were weakened.

Rollback keeps the original module directive and compiler together, retains the fixture inputs for review, and removes no user data. Switching off the new contract requires no migration or agent process changes.

The additional Android armv7 API 24 cross-build passed with the NDK and the same external-linker alignment, all four LOAD segments at 16 KiB. This does not change the shipped 32-bit runtime policy. Netcap passed all 13 test-bearing packages with Go 1.27.5 in its own unchanged module. Desktop Gradle compiled and passed 38 tests across MessageQueueManagerTest, QueueFilesTest and DesktopCodexTest. No APK, external CLI, account or hardware session was installed or exercised.

<a id="acp01"></a>

## ACP01 · 28 December 2026

The [migration audit](ARCHITECTURE.md#migration) covers the native enum order, shared and desktop storage, inactive controls, notification guard, memory and environment isolation. The version-one sidecar preserves owner facts without migrating or rewriting the native database. Unavailable and agent-created child records are read-only. Profile removal retains historical bindings. The app exposes no new launch route in this phase.

Android Gradle `:app:compileDebugKotlin` and `:app:testDebugUnitTest` passed 118 selected cases. The Android selection included the shared identity suite, chat compatibility, queue files, manager, memory, navigation, Settings, agent, Jarvis, Teams phase and environment tests. Desktop Gradle `:desktopApp:test` passed 91 selected cases with no skipped tests. The desktop build exercised the same Kotlin source, including owner separation, session journal, history, navigation, queue, Codex and profile storage.

T01 covers a disabled catalog, unknown or no-login account, same-label profiles, identical native session names, clone and rename, stale revision, different environment, removal and re-enable, read-only missing owner, a duplicate writer, stale closed handle, nested child conflicts, native and ACP queue entries, persisted attachments, draft and checkpoint links, interrupted backend, refusal of a future schema and recovery into a separate copy. The new queue test keeps an ACP message on its original key when presented with a rekey or replacement profile. Actual device UI, service-driven profile discovery, external agents and live credential stores remain untested.

**Rollback** · Keep the private sidecar and closed backup, disable ACP discovery and return to native selection. Restore only into a separate private directory. Existing app profile and desktop journal formats are unchanged.

<a id="acp02"></a>

## ACP02 · 28 December 2026

Linux x86_64, Go 1.27.5, source based on `f735667b`. [Connection](../../agy_ide_bridge/pkg/acp/conn.go), [wire](../../agy_ide_bridge/pkg/acp/wire.go), [dispatch](../../agy_ide_bridge/pkg/acp/dispatch.go) and [events](../../agy_ide_bridge/pkg/acp/events.go) provide the host-internal primitive. No app registration or live agent in this phase.

T02, W01 and negotiation checks used independent full-duplex pipes. Covered split multibyte and coalesced frames, CRLF, EOF, invalid UTF-8, nesting, duplicate keys, JSON batches, bad IDs, pre-init traffic, unsupported versions, v1 callback suppression after downgrade, unknown extensions, late completions, reused callback IDs, 20 concurrent decisions, timeout, expiry, blocked and short writes, history loss and stderr privacy. The initial oversized unterminated line test stalled because the reader waited to fill a second buffer. The corrected reader stops at the first excess byte. Fresh `go test -timeout=40s -race -count=20 ./pkg/acp/...` and `go vet ./pkg/acp/...` passed. `FuzzFrames` passed 65,158 executions in a 15-second fuzz campaign. The full bridge run passed 355 tests and subtests with the two existing live Codex tests excluded. Cross-compiled the package for Android arm64 and amd64, macOS and Windows amd64 and arm64, Linux arm and arm64. No production registration in the main package.

**Recovery** · Close the affected connection only. A previously dispatched request gets an unconfirmed result on transport loss. Reattach with the exact generation and cursor or request a new snapshot on a gap. Pending replies are invalidated on close. Never interpret a connection receipt as a completed turn.

<a id="acp03"></a>

## ACP03 · 28 December 2026

Base `6f668717`. [Host boundary](ARCHITECTURE.md) uses the existing private bridge credential, named operations and a fixed, offline example. T03 passed simultaneous and competing host claims, binary replacement, expired or revoked grants, same-name workspace replacement, stale leases, viewer disconnect and reconnect, EOF, a stuck child and a descendant ignoring TERM. In the interrupt case an unconfirmed receipt survived reopen without the synthetic prompt. Separate uncredentialed, remote, browser and custom-command requests were denied.

Go 1.27.5 passed `go vet ./pkg/acp/... .`, three ACP race runs, a complete bridge run with 365 passing cases and subtests (two opt-in live Codex cases excluded) and [the real loopback smoke check](../../scripts/acp/smoke.py). Linux amd64 stripped executable 23,490,720 bytes. Cross-compiled Linux arm64, Android arm64 and x86_64, macOS and Windows amd64 and arm64. Android ELF LOAD alignments were 64 and 16 KiB respectively. Runtime and descendant tests were Linux-only.

The initial full run hit the preexisting checkpoint deletion race. The manual test now sets a 90-day automatic retention under the settings mutex before aging its 40-day record. This preserves the manual 30-day deletion assertion. A first unsynchronized fixture change raced with warmup and was corrected. The corrected test passed 30 race-detector repetitions. Production retention is unchanged.

**Recovery** · Disable local access, stop only verified owned processes and preserve unsettled receipts. No external agent account or installation was used. Strict isolation of opaque programs and live Windows process trees remains unverified.

<a id="acp04"></a>

## ACP04 · 28 December 2026

Source based on `b204c710`. The existing full local bridge now supports typed open, prompt, one-use decision, cancel and receipt operations. The [shared Kotlin backend](../../app/src/main/java/ai/antigem/data/agent/acp/AcpChatBackend.kt) drives the Android picker, normal feed and message queue. The desktop local workspace adds the same review and approval controls, uses the desktop composer, queue manager and windowed feed, and keeps native chats separate. The example is text-only, scripted and local. No provider, MCP launch, project mutation, linked execution or installed third-party agent was used.

[Reproduction](../../scripts/acp/README.md). Python host smoke passed five repeated runs including reconnect, nonce conflict, two streamed text chunks, tool states, explicit denial and cancellation. Go vet and three ACP race runs passed. Five repetitions of the foreground approval and cancel test passed under the race detector. The first full Go suite had a Device Link fixture error opening an ephemeral transport. That case passed 12 unchanged repetitions and the serial suite passed 366 cases including subtests, excluding the same two live Codex checks. No Device Link protocol was changed.

`ANTIGEM_ACP_TEST_BRIDGE` pointed at the compiled Linux host throughout the Kotlin integration runs. T04 exercises a deliberate viewer disconnect before first update, reattachment, a pending decision, a single approval, a denial, stop, a rejected late decision, queue receipts, a fresh owner reading six persisted messages read-only and an unavailable bridge leaving native chat selected. Android compilation and 121 selected unit tests passed with no skips. Desktop compilation and 100 selected tests passed with no skips. The desktop Compose test opened the actual review, entered input, accepted the approval and asserted visible messages. Compared the existing app controls and the locally pinned Eta picker, header, backdrop, chat body and input references. The phone UI has not run on hardware. No emulator, APK install, publication or vendor account was used.

**Recovery** · Return to the existing native picker. A review can be dismissed before launch. End the owned fixture through the private channel or shut down the bridge. Keep the application index, queue and read-only history private. A missing service never redirects an ACP turn to another agent.

<a id="acp05"></a>

## ACP05 · 28 December 2026

Base `2d5afc4b`. The bundled agent offers a stable default and a per-launch Preview toggle. The resulting local target pins the negotiated dialect. The [Go activity reducer](../../agy_ide_bridge/pkg/acp/activity.go) tracks registration, foreground epochs and an independently reported background list. The [shared transcript projection](../../app/src/main/java/ai/antigem/data/agent/acp/AcpTimeline.kt) keeps the optimistic user row stable through either ordering of insertion and user echo. Only an associated epoch can end a submitted turn. Unknown outcomes, duplicate idle snapshots, child state and agent-originated updates do not authorize another send.

T05 included simultaneous v1 and v2 processes on the same host, strict and fallback negotiation, missing v1 callback grants, request cancellation before insertion, delayed and early acknowledgments, held input across unrelated work, an error after acceptance, retained background activity, unknown state, immutable parent relationships, independent child controls and a replay marker preceding the restored state. The child-target check initially rejected a test whose fixture had not registered its root. Registered that root explicitly and retested the rejection paths. Listing, closing and resuming were exercised over the preview host contract. The full picker controls for those actions belong to ACP10.

Go 1.27.5 vet passed, four consecutive race suites passed, and the bridge suite passed 378 tests and subtests excluding the two live Codex trials. The offline host smoke completed the approval, denial and cancellation flows with both protocols. All eight bridge targets in the ACP03 matrix compiled. The desktop selection passed 103 tests with both Compose examples and no skips. Android compilation and 123 selected JVM tests passed, including a repeat with the final host binary. No live provider, installed vendor agent, phone deployment or public release.

**Rollback** · Leave Preview disabled. Stop the affected process, keep its profile and local history, and open a new reviewed v1 session. Experimental operations stay outside the baseline registry. The example is a compatibility fixture and has no production agent account.

<a id="acp06"></a>

## ACP06 · 28 December 2026

**ACP06.1–3, T06, E · Private catalog on Android and desktop.** Source base `c1bc1fc3`. The app ships an attributed, byte-pinned [registry](../../app/src/main/resources/ai/antigem/acp/ORIGIN.txt) and 61 separate manual setup references. [Parser and filters](../../app/src/main/java/ai/antigem/data/agent/acp/AcpCatalog.kt), [source storage](../../app/src/main/java/ai/antigem/data/agent/acp/AcpCatalogStore.kt), [HTTP and inert icon reader](../../app/src/main/java/ai/antigem/data/agent/acp/AcpCatalogHttp.kt) and the [shared browser](../../app/src/main/java/ai/antigem/ui/chat/AcpBrowser.kt) keep origin, channel, format and release separate. Version negotiation still belongs to the bridge. Details distinguish compatible metadata from an observed installation. Only explicit refresh and icon actions contact the selected HTTPS origin. Credentials are per request, with no redirects, cross-origin cookies or automatic network activity. Private feeds must have a publicly routable HTTPS origin or be imported offline.

- `python3 -B scripts/acp/catalog.py --rows` reported 107 records. Exact snapshot comparison was clean, then changing a name and removing a release reported just those IDs. All 46 registry rows parsed including 25 binary, 22 npx and two uvx entries. 150 binary targets included 37 missing SHA-256 values. Verified the four Java resources in the compressed Android output. Desktop loads the same bytes.
- Offline Android `:app:compileDebugKotlin :app:testDebugUnitTest` and desktop `-p desktop :desktopApp:test` with the compiled Linux bridge and the selected ACP05 chat, owner, navigation, memory, Jarvis, Teams, queue, native and storage regressions. 133 Android and 114 desktop passed, zero skipped. Both ran ten [catalog cases](../../app/src/test/java/ai/antigem/data/agent/acp/AcpCatalogTest.kt), including 10,000 generated rows, exact eight-target distribution counts, unavailable platforms, query ordering, collisions, duplicate keys, untrusted URLs, damaged icons, untrusted formats, credential canaries, preview separation and a 304 response followed by offline failure and recovery. The Compose browser saved and found a saved favorite with zero endpoint calls. Separate examples still exercised both versions. The first Android run found malformed UTF-8 surfaced a different exception. Standardized the rejection and repeated both suites.
- **Recovery and scope** · R01–04, G01–03, G05, G07–08 at fixture level. Disabled a bad feed, restored its previous generation and retained independent local entries. Corrupt private pointers keep bundled browsing available without overwriting state. Only numeric SVG paths are projected, with unsupported assets falling back to text. No managed installer, account probe or vendor run. Real-host metadata, live TLS and proxy behavior, physical Android, other desktop OSs and the remaining release UI matrix still need qualification. Link launch remains off. Selective setup takes the exact source and ID into ACP07.

<a id="acp07"></a>

## ACP07 · 28 December 2026

**ACP07.1–3, T07, E · Shared editor and reviewed host initialization.** Source base `ea303e7b`. The guided, raw, import, revision and conflict views share [one document](../../app/src/main/java/ai/antigem/data/agent/acp/AcpDocuments.kt). The [host resolver](../../agy_ide_bridge/pkg/acp/profile.go) checks layers, selected inherited names, vault slot revisions and typed options. [Boundaries](ARCHITECTURE.md#acp07-profile-checks).

- `go vet ./pkg/acp/... .` and three race-enabled runs of the ACP packages passed. Offline `go test -count=1 -p=2 ./...` passed 382 tests with the two external Codex checks skipped. The reviewer example covered 24 simulated platform, account and project combinations with distinct identities. Tests exercised empty and removed entries, repeated switches, Windows collisions, quoting and length, no second expansion, cycles, invalid fields, optional fallback, secret canaries and cross-purpose or stale approvals. Fixed one malformed JSON fixture and a literal-mode default project bug. Denied testing started no process. The trusted test returned only an initialized version and reaped the fixture.
- Rebuilt the eight ACP00 targets with Go 1.27.5 including the NDK x86_64 bridge. Both Android targets retain at least 16 KiB load alignment. The separate Linux smoke lifecycle passed. No installed agents, packages, accounts or real prompts.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest` and desktop `-p desktop :desktopApp:test` with the shared bridge fixture and ACP06 regression selection passed 140 and 122 tests, zero skipped. Both document suites seeded all 174 routes. Exercised three-way conflicts, independently damaged private files, restoration, portable output, stale local edits, one-time settings and a fresh host without the old binding. The desktop UI workflow initially tapped a control below the visible region. Added scrolling and a visibility assertion. The targeted rerun and full selection passed from a new draft through review, approval and shutdown.
- **Recovery and scope** · G01–05 and G07–08, R11–15 and R46 in the offline scope. Preserve other profiles, load the previous valid generation and restore an earlier revision for future work. Recheck the exact host after any change. Real platform launch, persistent account storage, packages, interactive session options, callback features and final physical UI evidence stay in their respective phases. Current bindings expire on bridge exit.

<a id="acp08"></a>

## ACP08 · 28 December 2026

**ACP08.1–3, T08, E · Host acquisition, staging, activation and launch.** Base `3297ab10`. [Implementation and limits](PROFILES.md#acp08-managed-installation-boundary) · [Host fixtures](../../agy_ide_bridge/pkg/acp/internal/install/) · [Live-process upgrade](../../agy_ide_bridge/pkg/acp/install_linux_test.go) · [Kotlin integration](../../app/src/test/java/ai/antigem/data/agent/acp/AcpInstallTest.kt).

- Verified synthetic raw, ZIP, tar.gz and tar.bz2 artifacts. Denied path traversal, links, nonregular files, unsafe Unicode, case collisions, large expansion, digest mismatch, wrong target and missing disk capacity. Fake HTTP covered interrupted downloads, cancellation and valid and mismatched resume ranges. Fake managers enforced pinned npm, scoped names, Python extras, digest and lock checks, isolated environment, no package scripts, no Python source builds and mutation after installation. An isolated local Python interpreter loaded only the explicitly selected synthetic console entry point. No vendor downloads or system installs.
- Tested invalid approvals, concurrent staged work, independent retained versions, disabled versions, interrupted removal, a locked binary, activation, rollback while a real scripted chat remained live and preservation of an unmanaged executable. The shared profile path exercised source updates, actual fixture activation, message delivery, approval, queue scope, disable and connection changes.
- `go vet ./pkg/acp/... .`, three race-enabled runs, all eight bridge builds and the isolated Linux smoke test passed. Android load alignment remains at least 16 KiB. The first full run after the Python launcher change encountered unavailable loopback endpoints in Device Link enrollment and TLS. Both passed ten repetitions together. A serial rerun then failed to set up the permission transport. These fixtures chose a UDP port and assumed TCP could bind the same number. Changed the shared test helper to reserve a free pair before starting fallback. No endpoint assertion or production transport changed. All three cases passed ten repetitions after the fix, plus a race run and Device Link vet. A final full `go test -count=1 -p=1 ./...` passed 392 tests with the same two optional external Codex checks skipped.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` and desktop `-p desktop :desktopApp:test --rerun` passed 142 and 124 selected tests respectively with the final bridge and no skips. G01–05, G07–08, R04–12 and R47 covered at fixture level. Platform builds cannot qualify real userspace, installer versions, external networking, live accounts or physical UI. The app preserves user-owned files and choices. Revert to a retained tested build, select it in the draft and leave active sessions pinned.

<a id="acp09"></a>

## ACP09 · 28 December 2026

**ACP09.1–3, T09, E · Account review before session admission.** Base `0ac572a5`. [Local implementation](PROTOCOL.md#acp09-local-authentication-implementation) · [Host tests](../../agy_ide_bridge/pkg/acp/account_test.go) · [Shared integration](../../app/src/test/java/ai/antigem/data/agent/acp/AcpLoginTest.kt). The executable and profile scope stay fixed. No peer label acts as a credential.

- Go vet of the ACP packages and bridge, three race repetitions, the full offline set (399 passed, two external Codex checks skipped), eight target builds and the separate synthetic peer build passed. Tested v1 legacy descriptors, v2 typed descriptors and environment lists, malformed and duplicate method IDs, unknown types, scoped login, independent status handling, two competing logout requests, invalid authorization, changed identity, cancelled terminal and browser actions, locked vault and expiry after v2 insertion. The Linux PTY returned zero and seven in separate cases. Confirmed no automatic resend or stale attachment.
- `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` and `-p desktop :desktopApp:test --rerun` with both test executables passed 146 Android and 129 desktop tests, no skips. The shared cases cover real process boundaries and a fake browser opener. Desktop Compose confirmed the sign-in gate, disabled unknown method and logout cancellation. Verified no URL challenge or synthetic account address in private history. Both prior no-login paths remain covered.
- G01–05, G07, W12/W15 and R19–21 in the fixture scope. Revoke pending work and approvals, discard the login view and recheck the same host. Credentials are temporary and scoped. No actual provider, account, browser navigation, physical Android, Windows console or macOS login was used. Interactive headless authorization and full platform behavior remain separate qualification.

<a id="acp10"></a>

## ACP10 · 28 December 2026

**ACP10.1–3, T10, E · Session and local history.** Base `64a6e955` · [Implementation](PROTOCOL.md#acp10-session-ownership-and-recovery) · [Go scenarios](../../agy_ide_bridge/pkg/acp/sessions_test.go) · [Shared integration](../../app/src/test/java/ai/antigem/data/agent/acp/AcpSessionsTest.kt).

- Three race-enabled ACP runs, Go vet of the ACP packages and bridge, 405 full offline Go tests (two external Codex cases skipped), the Linux smoke check and eight bridge builds passed. Exercised v1 load and resume, v2 optional replay, no rows with continuation, empty and repeated cursors, child replay before and after root completion, interrupted streams, marker plus error, a successful response with a missing marker, early unknown IDs, stale generation, in-use deletion, multiple viewers and a replaced additional directory. No replay callback produced an executable action. Short gaps recovered from bounded memory. An expired approval could never be renewed.
- 153 Android and 137 desktop selected checks passed with both compiled synthetic binaries, no skips. Desktop Compose restored the second page, showed one copy of a response and closed the session while keeping the local transcript. The offline reopen test used a bridge that would throw on any lookup. Checked local rename/hide/unhide, a separate clear action, interrupted receipts, draft persistence and read-only warning behavior.
- During qualification a duplicate-native-ID guard initially conflated the two protocol versions. Scoped it to the original profile, account, workspace and dialect. A read-back comparison found that a clock-based default could omit timestamps. Made them explicit and added an immediate-serialization regression. Android caught mismatched classes during overlapping source edits. Retested `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` and `-p desktop :desktopApp:test --rerun` from the settled source tree. The tests keep the old and resumed application IDs independent.
- **Recovery** · W07, R25–29, G01–05 and G07–08 in the fixture scope. Freeze on unrecoverable gaps. Keep receipts and saved messages until explicitly cleared. Offer a separately reviewed fresh draft. Vendor replay behavior, device UI, larger release workloads and live Link evidence remain unqualified.

<a id="acp11"></a>

## ACP11 · 28 December 2026

**ACP11.1–3, T11, E · Profile inspection and live session settings.** Base `c4f327f9`. [Host implementation](../../agy_ide_bridge/pkg/acp/controls.go), [peer and scenarios](../../agy_ide_bridge/pkg/acp/controls_test.go) and [shared app integration](../../app/src/test/java/ai/antigem/data/agent/acp/AcpControlsStateTest.kt). A distinct inspection review may initialize and ask about options but cannot open a session. System instruction and ordinary context blocks have separate delivery paths.

- Go vet, three race-enabled ACP runs, eight bridge targets and 410 offline Go tests passed. The two opt-in external Codex cases stayed skipped. Exercised pre-session probing, 1,000 settings, grouped and unknown categories, typed v1/v2 values, opaque controls, stale selections, rejected override, v1 mode fallback, v2 setup replacement, command changes, empty lists, first-block ordering, explicit acceptance and a replaced writer. The first submitted command retained its arguments and the selected context arrived in a later block.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` and desktop `-p desktop :desktopApp:test --rerun` passed 157 and 142 selected tests with no skips. The Compose workflow resolved a mandatory mismatch and observed removal of an effort setting after a model switch. Both app suites exercised inspection through the real bridge with a synthetic agent. Android initially diagnosed a nullable update payload. Added the missing guard. Two later compiler clients disconnected before a result. Stopped a memory-constrained Serial GC retry after sustained allocation failures. A single-use G1 worker with a 4320 MiB heap completed the full selected Android run. No project build flags changed. The desktop run used the same shared control sources. The Linux private bridge smoke case passed.
- G01–05, G07, W09 and R23–24 covered at fixture level. Reload confirmed controls on a stale revision. Keep unknown types inert. A rejected change leaves the previous profile available. Physical UI, external profiles and vendor helper behavior still need live verification.

<a id="acp12"></a>

## ACP12 · 28 December 2026

**ACP12.1–3, T12, E · Content, safe rendering and activity projection.** Base `b493222e`. [Boundaries](EXPERIENCE.md#acp12-implementation-boundaries) · [Host fixtures](../../agy_ide_bridge/pkg/acp/content_test.go) · [Shared integration](../../app/src/test/java/ai/antigem/data/agent/acp/AcpContentTest.kt).

- Go vet and three race-enabled ACP runs passed. Full offline Go regression passed 411 tests with two external Codex cases skipped. All eight target builds and a separate Linux smoke run passed. Tested ordered text, image, audio, embedded text and blob, links, annotations, shape and Base64 checks, aggregate limits, missing capabilities and file confinement.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` passed 163 selected cases. Desktop `-p desktop :desktopApp:test --rerun` passed 149. Zero skips. Scripted v1 and v2 turns mixed media, duplicate text, changing tools, notice, unknown update, plan replacement, cumulative usage and split terminal bytes. The desktop scroll fixture kept its older window while the latest reply advanced. Checked private recovery, malformed data, pending copies, export masking and no implicit connection while rendering.
- A v1 fixture reused an earlier tool ID across turns. Scoped the new card to the current turn and repeated multi-turn regressions. Fixed a first-echo duplication case in preview and the Android suggestion guard left over from the initial text-only route. G01–05, G07 and W08 under synthetic input. The renderer falls back to inert text and bounded placeholders. Actual codecs on physical devices, long release workloads and external agents need further qualification. No media fetch, user credential, vendor agent, emulator or application installation used.

<a id="acp13"></a>

## ACP13 · 28 December 2026

**ACP13.1–3, T13, E · Typed multi-viewer decisions and inbox.** Base `87c39782`. [Authority boundaries](EXPERIENCE.md#acp13-local-decision-surface) · [Go scenarios](../../agy_ide_bridge/pkg/acp/decision_test.go) · [End-to-end cases](../../app/src/test/java/ai/antigem/data/agent/acp/AcpDecisionsTest.kt). A version-specific review handles only currently offered choices. Persistent answers must also pass profile policy and confirmation. Input remains in memory while the same owner and ticket are live.

- 417 Go tests passed with two external Codex cases skipped. Go vet, three race-enabled ACP runs, all eight targets and Linux smoke passed. Race tests admitted one of two authorized viewers. Covered concurrent child and parent scopes, expiry, same-ID reuse, both dialects' cancellation, stale or forged proof, command mutation, foreign sessions, secret-like fields, invalid schema, numeric boundaries, typed defaults, v1 patterns and v2 browser consent. The original direct-dispatch receipt case caught missing registration of a confirmed session ID. Bound it at the response and repeated the original checks. A valid v1 tool-ID-only request now uses only current confirmed tool details and marks missing detail.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` including the existing notification policy and the new private alert projection passed 171 cases. Desktop `-p desktop :desktopApp:test --rerun` passed 153. No skips. Approved forms preserved actual numbers and booleans. A bad date left the form pending. Verified a distinct child URL using a synthetic opener. Desktop Compose exercised keyboard switching, closing and opening the inbox, cancel and decline. G01–05, G07, W01/W04, W12 and R40–41 offline scope.
- **Recovery** · On loss remove local attention state, resubscribe only to live host choices and never resubmit an answer automatically. The tests used no real account, website or payment information. Android notification delivery, screen-off behavior, OS rotation and accessibility remain physical checks. Form editing state is connection-local and not restored after process death.

<a id="acp14"></a>

## ACP14 · 29 December 2026

**ACP14.1–3, T14, E · Reviewed v1 file requests.** Base `41a4e608`. [Host and recovery boundaries](ARCHITECTURE.md#acp14-file-boundaries) · [Go fixtures](../../agy_ide_bridge/pkg/acp/textfile_test.go) · [Shared tests](../../app/src/test/java/ai/antigem/data/agent/acp/AcpFilesTest.kt). G01–05 and G07, W02, W13 and R35–36 under disposable offline conditions.

- Go vet, three race-enabled runs of `./pkg/acp/...`, and full offline `go test -count=1 ./...` passed with 425 cases and two external Codex cases skipped. All eight targets built. Checked Android load alignment and the private Linux lifecycle smoke. Regenerated-table check and all four inventory tests passed. Tested ranges and Unicode, empty and binary input, editor choice, effects against a changed disk, project replacement, hard links, symlink swap, child root escalation, high-impact confirmation, decline, cancel and withdrawal, missing parent, simulated storage failure, simultaneous writers and an interruption immediately after replacement. Recovery recognized the already-written revision without a second effect. The first restart test left a second fixture with the same peer ID active, which correctly blocked opening the next session. Closed that fixture before retrying the test.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` passed 175 cases and desktop `-p desktop :desktopApp:test --rerun` passed 157, no skips. The synthetic peer requested one line and a replacement. Verified stale-diff recovery, scoped undo, separate policy withdrawal and transcript exclusion. The Android editor adapter updated a clean tab, preserved new edits as a conflict and refused host changes. Narrow desktop Compose exercised separate preview and approval buttons.
- **Recovery** · Withdraw the affected capability, return to the exact host and project, then compare the current file with the private before-image. Confirm restore only on a matching revision. Known failures before the replacement restore the prior record. Ambiguous outcomes stay blocked. Actual full volumes, hostile writers bypassing advisory locks, real mobile document-provider behavior and Windows and macOS filesystem semantics remain runtime checks. No device install, vendor or account used.

<a id="acp15"></a>

## ACP15 · 29 December 2026

**ACP15.1–3, T15, E · Supervised commands and display-only items.** Base `33a03697`. [Lifecycle](ARCHITECTURE.md#acp15-terminal-ownership) · [Go scenarios](../../agy_ide_bridge/pkg/acp/terminal_test.go) · [Packaged-host tests](../../app/src/test/java/ai/antigem/data/agent/acp/AcpJobsTest.kt). G01–05, G07, W06, W08, W12, W14 and R37 offline exercises.

- Go vet, three race-enabled ACP runs, full offline Go regression with 432 tests passed and two external Codex cases skipped. Four cancellation, disconnect and revocation checks passed eight more times under the race detector. Built all eight targets, checked Android load alignment and ran Linux lifecycle smoke. A synthetic process exercised real argv boundaries, a minimal environment, high-volume stdout and stderr, a multibyte tail, pending and completed waits, wait cancellation, cross-session refusal, kill, two releases and descendants holding the output pipe. A detached viewer could return, inspect and withdraw. Lost connections terminated live commands. A historical running receipt appeared as uncertain. Confirmed that a live child’s item grant is independent of session cancellation and another item with the same ID.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` passed 178 cases and desktop `-p desktop :desktopApp:test --rerun` passed 161 cases with no skips. The first draft of a Go fixture referenced a missing test helper. Corrected the fixture and reran the checks. Desktop Compose verified both command acknowledgments, launch, release and retained output. The preview peer reported a paused tool and idle foreground with a live display, split a control sequence and a Unicode character across chunks, changed dimensions and confirmed exit separately from cancellation acceptance. Forged and repeated tokens failed.
- **Recovery** · Withdraw the command group, check the observed exit and review any uncertain process on its original host. The client never retries a command to recover output. No command is launched from v2 terminal output or from interactive login. Job Object runtime behavior on Windows, macOS process groups, Android OS lifecycle and live agents require target evidence. Synthetic Linux children and temporary private state only.

<a id="acp16"></a>

## ACP16 · 29 December 2026

**ACP16.1–3, T16, E · Reviewed MCP service access.** Base `d98c870a`. [Trust model](ARCHITECTURE.md#acp16-reviewed-mcp-connections) · [Bridge scenarios](../../agy_ide_bridge/pkg/acp/mcp_test.go) · [Shared cases](../../app/src/test/java/ai/antigem/data/agent/acp/AcpMcpTest.kt). G01–05, G07, W02, W12 and R38 with isolated host, catalog and process fixtures.

- Go vet, three race-enabled ACP runs and full offline regression passed 443 cases with two external Codex checks skipped. Eight targets compiled with Android alignment inspected. Linux smoke passed. Five alternating Linux Link-only starts per binary with `scripts/acp/idle.py` showed no IP listener. The 15 and 16 binaries were 24,686,752 and 24,871,072 bytes, median readiness 9,492 and 7,043 µs, idle RSS 22,000 and 23,372 KiB respectively. Short local samples under build load do not establish a performance trend. `go test -race -tags acp_lease_test -run TestMCPMinimumLifetime -count=1 -timeout=90s ./pkg/acp` passed separately against the real one-minute deadline. An initial helper returned the wrong arity. Corrected the compile error before running the final suites.
- Served separate dummy servers, selected one, declined one and rotated the selected configuration. Rejected duplicate names, blocked tools, recursive endpoints and delegation tool names, a missing program, a closed loopback endpoint, wrong transport, old consent, missing credentials, changed account, untrusted origin and another host. Exercised empty and partial inventories. The real stdio adapter, HTTP JSON and event-stream responses and v1 legacy SSE all returned a targeted test result. Both resume paths required a new selection. Verified v2 command, file read and write reviews and revocation before a pending write.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` passed 211 cases, including native MCP, prompt and extension regressions. Desktop `-p desktop :desktopApp:test --rerun` passed 165. No skips. Tested reviewed v1 stdio with a temporary credential, app-owned v2 file access and an empty list with no inherited service. Desktop Compose tested selection, a cleared secure field, launch review, the distinction between declared and used, and revocation. The first Android compile flagged the older visual masking API. Switched to the secure field and repeated the client checks, including byte and newline bounds.
- **Recovery** · Withdraw one grant, refresh its original host configuration and explicitly review a replacement session. No live MCP vendors, external credentials, account actions, installs or new listening ports used in the app. Tests used disposable loopback listeners. The broker implements the tools surface only. Live interoperability, dynamic server-specific extensions and operating-system integration remain separate.

<a id="acp17"></a>

## ACP17 · 29 December 2026

**ACP17.1–3, T17, E · Native child sessions and dedicated assignment results.** Base `1f3b55e0`. [Ownership and limits](EXPERIENCE.md#acp17-child-sessions-and-dedicated-assignments) · [Branch cases](../../agy_ide_bridge/pkg/acp/branches_test.go) · [Assignment cases](../../agy_ide_bridge/pkg/acp/assignment_test.go) · [Client tests](../../app/src/test/java/ai/antigem/data/agent/acp/AcpAssignmentsTest.kt). G01–05, G07, W03, W06, W10–11 and R40–43 offline.

- Go vet, three race-enabled ACP runs, 453 passing full offline Go tests and two external Codex checks skipped. Eight cross-target builds, Android alignment inspection and Linux private-host smoke passed. Rejected reparenting, cycles, unannounced traffic, stale control tokens, cross-parent reads, worker reuse, wrong owner and conflicting writes. Root completion and cancelling one child preserved another child's request. Verified five simultaneous worker completions in a single claimed batch, receipt recovery after a lost acknowledgment, no second consumer, duplicate suppression, interrupted or absent parent, retained uncertain reports across restart, model change, bounded Unicode text, empty output, background cancellation and partial settlement. The first test draft had a missing package header. Separated the scripted worker executable from the test cases and reran them.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` passed 219 cases and desktop `-p desktop :desktopApp:test --rerun` passed 175 with no skips. Both dialects exercised public child text, a linked pair of directed messages, nested cancellation, read-only history and distinct identities. A scripted worker alone received its decision. A held wait detached safely. The parent issued zero prompts until explicit user return. Kept distinct progress and answer messages after fixing a test that expected a single assistant row. A desktop assertion originally matched both the child row and an owner label. Scoped it to the child row and verified its running state. Additional Compose tests covered backing out of a report transfer. An Android run caught the login inspection race during a browser callback. A late busy snapshot could replace a completed login at the same account epoch. Released the busy flag atomically with a sequenced host snapshot and ignored obsolete reads on the client. Added a deterministic reverse-order case and repeated the race-enabled Go account, login and browser checks six times before repeating the full suites.
- **Recovery** · Turn off new delegation, retain undecided or uncertain work on the same host and inspect the original worker before acting. Notifications and reports never serve as new user input. No live endpoint, installer, account or actual billing was used. OS process death, real provider-controlled delegation and cross-device recovery require their own environment. The Rust coordinator and native callers remain separate integrations.

<a id="acp18"></a>

## ACP18 · 29 December 2026

**ACP18.1–3, T18, E · Scoped paired access.** Base `45fef18f`. [Trust and handoff](ARCHITECTURE.md#acp18-device-link-boundaries) · [Wire cases](../../agy_ide_bridge/pkg/devicelink/acp_test.go) · [Operator check](../../agy_ide_bridge/pkg/headless/acp_linux_test.go) · [End-to-end clients](../../app/src/test/java/ai/antigem/data/agent/acp/AcpDeviceLinkTest.kt). G01–07 synthetic scope, W12 and R39–41.

- 462 offline Go tests passed. Two external Codex cases skipped. Vet and three race-enabled runs passed for ACP, Device Link and headless. Exercised loopback QUIC and TLS/TCP, grant expiry and withdrawal during review, invalid lane, stale session ID, wrong conversation, repeated permission, wrong turn stop, interrupted reader and cursor loss. The first network fixture replaced the live registry pointer. The race detector identified the test-only write. Changed the fixture to publish into the existing registry, fixed a spelling error and passed four focused race repetitions. The first owner test used a non-private temporary root. Kept the permission check and used a new private subdirectory. Started a scripted agent under the Linux operator, checked pending and service withdrawal and verified the headless HTTP boundary.
- Eight target builds and Linux smoke passed. Five interleaved `scripts/acp/idle.py` runs with the prior and current builds confirmed no IP listener before activation. Linux sizes 24,998,048 and 25,104,544 bytes. Median startup 18,717 and 10,261 µs. Median RSS 24,912 and 24,636 KiB. Local observations under concurrent load only.
- Android `:app:compileDebugKotlin :app:testDebugUnitTest --rerun` passed 250 selected tests. Desktop `-p desktop :desktopApp:test --rerun` passed 218. Zero client skips after supplying `DL03_GO_TEST` from `go test -c ./pkg/devicelink` for the existing pairing and HTTP tests. Desktop Compose verified opening a review without accessing the identity store or network. Three disposable installations included one actual Link-only client without a local agent endpoint. Verified both readers, one exclusive message grant, preexisting name conflict, swapping aliases without moving permissions, explicit excerpt, no inheritance on slot reuse and disconnection. The duplicate-name refusal was first seen while constructing the test. Retained it as a negative case and then used distinct approved aliases.
- **Recovery** · Revoke the individual operation, withdraw the offered resource or stop the link. Check unsettled effects at the source. The legacy reader remains read-only and no installation, live account, real remote endpoint or physical device was used. Android Keystore, desktop OS vaults, actual Termux and chroot routes, LAN reachability, long-lived renewal and mixed hardware remain external evidence.

<a id="acp19"></a>

## ACP19 · 29 December 2026 · Thread transfers and Android app callers

**ACP19.3 and part of T19.** Base `cb5c6d2c`, Linux x86_64, Go 1.27.5, temporary local bridge and scripted peers. At this checkpoint ACP19.1, ACP19.2, T19 as a whole and the exit review were open. See the [resumed checks](#acp19-resumed-on-intel-macos). These results predate the handoff and do not qualify the final Android adapters.

- The focused race-enabled Go check for `./pkg/acp` returned `ok` in 16.416 seconds. The saved summary has no per-test count. The host and test executable were also built for the desktop fixtures. Full Go regression, vet, cross-builds and smoke are pending for ACP19.
- Desktop `-p desktop :desktopApp:test` passed **3 tests, 0 skipped, 0 failures** in the combined run. The initial compile lacked the serialization import for `encodeToString`. After adding it, both [AcpThreadTest](../../app/src/test/java/ai/antigem/data/agent/acp/AcpThreadTest.kt) cases passed. The combined run repeated those two and [AcpIntegrationsTest](../../app/src/test/java/ai/antigem/data/agent/acp/AcpIntegrationsTest.kt). No additional passes counted for the repeat.
- A scripted v2 original and v1 specialist covered direct send with no parent message, explicit primary switch, return with missing messages, attribution, a held queue, an unavailable specialist and a read-only reopen. Projection checked gaps, edits and exclusion of synthetic sensitive data. The fake service client exercised all four caller identities, disabled access, wrong owner, project or route, loops, duplicate delivery, changed review, revocation and a simulated quota block. Each accepted example returned one public answer to its caller. The parent's message list stayed empty. This does not measure provider billing or exercise the Android Teams and Jarvis adapters.
- Android `:i18n-core:compileDebugKotlin` passed. The separate `:app:compileDebugKotlin :app:testDebugUnitTest` run emitted Kotlin warnings and a Gradle metaspace warning. Its log ended during resource processing without a final build result or current unit test XML. Mark this run **interrupted**. Repeat on the receiving PC. No new app checks ran during the checkpoint request.
- Recovery still needs an interrupted caller, revocation after report creation, unavailable original and safe departure from an exhausted account. Retain pending receipts and original ownership. Do not replay unconfirmed work. No live provider, hardware or installation evidence for this phase.

### Resume checks on a Linux development PC

Use the app root and the same shell. Check the two pinned Termux submodules with `git submodule status`. Use JDK 21, the Android SDK, Go 1.27.5 and prepared dependency caches. The version file under `pkg/buildinfo` is generated and ignored. Regenerate it before running Go directly. The binaries below are disposable. A fresh checkout does not carry the previous machine's test paths.

```sh
set -e
export GOTOOLCHAIN=go1.27.5 GOPROXY=off
fixtures=$(mktemp -d)
export ANTIGEM_ACP_TEST_BRIDGE="$fixtures/bridge"
export ANTIGEM_ACP_TEST_PEER="$fixtures/acp-peer"
export DL03_GO_TEST="$fixtures/link-peer"
cp version.json agy_ide_bridge/pkg/buildinfo/version.json
(
    cd agy_ide_bridge
    CGO_ENABLED=0 go build -ldflags="-s -w -checklinkname=0" -o "$ANTIGEM_ACP_TEST_BRIDGE" main.go
    go test -c -o "$ANTIGEM_ACP_TEST_PEER" ./pkg/acp
    go test -c -o "$DL03_GO_TEST" ./pkg/devicelink
)
./gradlew --offline :app:compileDebugKotlin :app:testDebugUnitTest --rerun \
    --tests '*Acp*Test' --tests '*Team*Test' --tests '*Jarvis*Test' \
    --tests '*Home*Test' --tests '*Widget*Test' --tests '*ChatAlertDeliveryTest' \
    --tests '*MessageQueueManagerTest' --tests '*QueueFilesTest' --tests '*Project*Test'
./gradlew --offline -p desktop :desktopApp:test --rerun \
    --tests '*Acp*Test' --tests '*MessageQueueManagerTest' --tests '*QueueFilesTest'
```

Inspect `app/build/test-results/testDebugUnitTest` and `desktop/desktopApp/build/test-results/test` for skipped process tests. Run Gradle builds sequentially on memory-constrained hosts. The commands above are a starting selection. Before acceptance, include the [common regressions](ACCEPTANCE.md#common), native agents, navigation, Settings, Device Link, workspace and history plus [bridge qualification](../../scripts/acp/README.md). Keep unavailable or skipped checks explicit.

### ACP19 resumed on Intel macOS

Base `6d6329d1`, Darwin 22.6.0 amd64, Microsoft JDK 21.0.13, Gradle 9.6.1 and Go 1.27.5. Both pinned Termux submodules matched. The original Linux run remains interrupted. Generated the ignored version file and rebuilt all three temporary executables as above. The local Go default was 1.27.3, so Go fetched the module's pinned 1.27.5 toolchain. Gradle's initial offline pass lacked Kotlin stdlib-jdk8 1.9.10. Retried with dependency resolution and Android SDK downloads disabled. The first compile ran string generation before the two recovery labels were added and failed with two unresolved references. Repeated string generation from the source. The test JVM uses a private canonical temporary directory to avoid macOS temporary path aliases.

- `python3 -B scripts/acp/smoke.py "$ANTIGEM_ACP_TEST_BRIDGE"` passed on macOS. `GOPROXY=off go test -p 1 -json -count=1 ./...` passed 442 test cases, zero failures. Skips were the Linux operator test and the two live Codex tests. Build-tag exclusions and the Linux handoff numbers are separate. Three race-enabled repetitions with `go test -p 1 -race -count=3 -json ./pkg/acp/... ./pkg/devicelink ./pkg/headless` returned 555 passes, three skips of the Linux operator case and zero failures or reported races.
- [Thread scenarios](../../app/src/test/java/ai/antigem/data/agent/acp/AcpThreadTest.kt) cover source quota, destination quota, a stale original, partial history, queued work and context changes between the two boundary checks. The quota flags are synthetic. [Desktop picker](../../desktop/desktopApp/src/test/kotlin/ai/antigem/desktop/shell/AcpChatPaneTest.kt) starts from two scripted, reviewed sessions. [Caller scenarios](../../app/src/test/java/ai/antigem/data/agent/acp/AcpIntegrationsTest.kt) distinguish the consumer from the agent and the host. [Android adapter scenarios](../../app/src/test/java/ai/antigem/data/agent/acp/AcpAndroidAdaptersTest.kt) use the real Teams turn runner and Jarvis task adapter with in-memory manager and task callbacks. [Notification projection](../../app/src/test/java/ai/antigem/data/attention/AcpAttentionTest.kt) checks open-only handling with synthetic canaries.
- Recovery scope includes rebuilding the caller adapter over the original live parent after withdrawal. A stale actor cannot inspect or acknowledge the report. Explicit acknowledgment does not start another turn. Live provider billing, OS notification delivery, real voice hardware, physical Android, Termux, chroot and remote installations remain outside this scripted run.
- The first completed Android selection ran 182 cases, with 180 passes, two failures and no skips. Production compilation began before the final changes to Teams DM refusal and clearing cached thread rows. The later tests hit the previous `sendForDisplay` branch and saw a retained thread. Recompiled with both changes. The Android JVM full run (`:app:compileDebugKotlin :app:testDebugUnitTest --rerun`) passed **all 84 ACP cases**, including both failures, with no ACP skips. Whole suite **849 passed, 9 failed, 3 skipped**. All nine failures are at `CodexTranscriptTest.kt:26` loading the [previously missing recordings](../background_processes/verification.md). Neither the checkout nor its local Git history supplies those inputs. Two OpenCode transcript cases require unavailable recordings. One Termux wrapper case requires Linux. No change to these tests or recordings. Other AGY, Codex, Claude, DSH, OpenCode, queue, Teams, Jarvis, Device Link, history, navigation, backup and Settings regressions ran in this suite.
- Desktop `-p desktop :desktopApp:test --rerun` initially returned 483 passes and two failures. The picker test scrolled a visible button with no scrolling parent. The decision privacy scan raced the final history snapshot rename and attempted to open a vanished temporary file. Scroll only when needed and join the fixture's child work before scanning all files. Both affected cases passed in the four-test focused repeat. Full repeat **485 passed, 0 failed, 0 skipped**, including **95 ACP**. The Compose picker pinned the specialist, selected Direct message, chose Make primary, reviewed and sent. The bridge counter observed one prompt to the specialist and none to the original. The assignment path observed one worker start and no prompt before a confirmed return. `python3 -B scripts/acp/test_ledger.py` passed all four cases.
- **Final Android selection** · Recompiled after the Jarvis stop race and damaged-index fallback changes. The handoff command, extended with native AGY, Claude, DSH, Codex progress/plugins/subagents/MCP, OpenCode auth/P4/tool/notices/web, compatibility, backups, history, navigation, Settings, workspace, Device Link and Local tests passed **380 cases, 0 failures, 0 skips**, including all 84 ACP cases. The prior full-suite failures remain recorded separately. Repeats are not additional coverage.
- **T19 and exit review** · Accepted for the local scripted Android JVM and macOS desktop scope, G01–05 and G07 automated portions, R33, R43, R46 and R49. Reviewed app access withdrawal, owner-only recovery, stale transfer refusal and zero parent prompt attempts. No user data or paid model used. No separate vet, cross-builds or Linux rerun in this continuation. OS accessibility, full G05 device behavior, physical performance, live providers and distribution remain external gates in ACP21–23. Disable individual callers under App access. Retain the host report and local lookup for the original session. Do not retry uncertain work automatically.
