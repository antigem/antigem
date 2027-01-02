# ACP22 qualification · 29 December 2026

**Local synthetic and SDK testing only. Release withheld.** [Test instructions](../../../scripts/acp/README.md#acp22-reproduction) · [Exit criteria](../ACCEPTANCE.md) · [Pilot plan](USABILITY.md)

The [1–2 January ARM64 Termux survey](TERMUX.md) covers installation and startup for the 46 registry entries, plus separate checks for six directory listings. It records account review, session creation and a local text mock separately. The provider scorecard below describes the original 29 December run.

## Scorecards

| Population | Observation | What remains |
| --- | --- | --- |
| Discovery | 46/46 registry IDs and 61/61 directory entries inventoried separately | No provider endorsement. [Rows and exact versions](sources.tsv) |
| Protocol | 29/29 v1 and 22/22 v2 method directions and stale-generation checks passed | [Method checks](methods.tsv) cover a subset of obligations. No version-wide conformance percentage |
| Agent workflows | Three model-free SDK combinations exercised. 0/348 registry route and dialect pairs tested with a provider | No live billing, account or coding coverage claimed |
| Unaided completion | Zero participants. Rate unavailable | First-time, expert, assistive technology and device cohorts pending |

The code under test includes local support changes after `047ad4bd`. Refresh this record when a dependency or catalog entry changes. The bridge was built using Go 1.27.5 on macOS Intel, Darwin 22.6.0, CGO off, with the checked-in version file. Android JVM and desktop ran under JDK 21 with Gradle 9.6.1 on the same host.

## Pinned input comparison

The two [v1.39.1](https://github.com/agentclientprotocol/agent-client-protocol/releases/tag/schema-v1.39.1) and [v2.0.0-beta.9](https://github.com/agentclientprotocol/agent-client-protocol/releases/tag/schema-v2.0.0-beta.9) tag objects resolved to [commit 5ae7a2a](https://github.com/agentclientprotocol/agent-client-protocol/tree/5ae7a2a51d74f0856c2d4264db21bd23ef3c93fd/schema). All eight independently retrieved baseline and unstable schema and method-map files matched [the lock](../../../scripts/acp/lock.json) byte for byte. Embedded description digests matched. The separate app prose obligations are inherited from the current lock. No claim is made that all independently published website prose was compared.

| Version | Method | Gate | Definition | Envelope | App prose | Total baseline | Overlay differences |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| v1 | 29 | 38 | 3,638 | 42 | 15 | 3,760 | 1,413 |
| v2 Preview | 22 | 22 | 4,200 | 201 | 13 | 4,460 | 1,760 |

The offline reader accounts for all 11,393 keys. Every baseline method is associated with its handler, gate and a related passing scenario. The separate direction test checks the recipient, envelope classification, stale-generation denial, and rejection of disallowed calls. It does not prove every successful operation, nested constraint, lifecycle rule, headless behavior or negative response. The full row listing conservatively keeps the 8,220 baseline obligations unverified for complete conformance and 3,173 overlay differences disabled. A related test cannot silently change those labels.

The [registry](https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json) returned format 1.0.0 with SHA-256 `6add3121d2b958ba4bbb076d55bd59b882d90043f9c916ef9fe4d1c3512747d9`. Both snapshots passed the inert publication-shape checks, including attribution fields and HTTPS license and archive links. This checks field shape only. It does not validate publishers or license suitability. The [published format](https://github.com/agentclientprotocol/registry/blob/main/FORMAT.md) separates preview metadata. The original app snapshot remains unchanged.

- 43 unchanged entries. No additions, removals, duplicate IDs or publisher changes. Only version and distribution changed for minimax-code 0.9.2 → 0.9.3, qoder 1.2.6 → 1.2.7 and qwen-code 0.33.1 → 0.34.0.
- 25 IDs offer binary packages, 22 offer npx and 2 offer uvx. Three IDs offer two routes. Across 150 binary targets, 37 lack digests. The 174 test candidates per dialect comprise 150 binary targets and 24 package routes with no assumed host. This is a planning denominator, not a supported-target count. No distribution was downloaded or activated.
- The 61 manual links are separate. Their identifiers derive from setup URLs. Their names never confer registry identity or host access.

## Independent process checks

| Peer built from pinned test dependency | Host and account | Dialect | Checked | Exclusions |
| --- | --- | --- | --- | --- |
| Ironpark acp-go v0.10.0 dual-agent 0.1.0 | macOS x86_64, no login, native binary | v1 | New session, two indexed echo turns, receipts, stop and stale viewer. Listing correctly unavailable | No live vendor or persistent history |
| Same dual-agent | Same | v2 Preview | New session, listing, two insertions with distinct replies, terminal state and stop | No provider execution |
| Coder acp-go-sdk v0.20.0 example/agent | Same | v1 | Listing, two permission rejections with replies, independent cancellation and stale-answer checks | No v2 decoder or real file edit |

The independent examples are built from the unchanged SDK sources. They are outside the bridge module. The test process uses an empty temporary project, no provider credentials and no command arguments. The first history-list attempt omitted its nonce and received HTTP 403. Kept that negative case. A fresh nonce succeeded on both peers advertising listing. The Kotlin clients additionally ran three prompts on each of two simultaneous Ironpark sessions. Each reply stayed with its own session, with one canonical user message per turn. Coder cancellation can race completion, so the test requires a terminal observation, no pending ticket, no duplicate send and no project mutation.

The isolated decoder probe compared thirteen fixed cases. Local and Ironpark matched thirteen each. Coder matched seven v1 cases and skipped six v2 cases. The v1 microbenchmark ran 10,000 decodes per implementation with GOMAXPROCS=2. Local 299.4 ns/op and 16 B/op, Coder 753.2 ns/op and 97 B/op, Ironpark 1,148 ns/op and 529 B/op. This compares only one small response and the local probe reads only selected fields.

## Stress and resource observations

- In both versions the production Go decoder accepted 100,000 synthetic updates. The pager processed one million total events per version, including 900,000 directly emitted synthetic rows. The retained event accounting maximum was 1,207,296 bytes for each. A lagging cursor produced an explicit gap. The most recent 1,024 events were recovered in order. No claim of a million fully decoded messages or a loaded phone transcript.
- Two workers at a time served 100 assignments for one parent. Reclaimed all 50 batch receipts, then acknowledged them. No duplicate continuation or parent prompt. A delayed reader saw a valid UTF-8 terminal tail of 131,072 bytes after 67,112,968 input bytes. The race-enabled run had 139 delayed reads.
- The shared Kotlin reducer processed 100,000 mixed activity updates on each client. It capped tools, private details, notices, terminal text and unknown labels. The saved projection excluded synthetic private values. The existing 10,000-record catalog and 1,000-option fixtures ran separately.
- Android JVM passed 392 selected tests including 95 ACP. Desktop passed 498 tests including 108 ACP. Neither client skipped a case. Full Go with the pressure tag passed 479 cases, with the Linux operator and two live Codex checks skipped. The subsequent 51 direction subtests and their parent passed separately under the race detector. No double credit for repeated tests. ACP19's missing native transcript data is still absent.

### Link-only idle comparison

Five alternating launches per binary, private Unix control socket, 250 ms before RSS sampling with macOS ps. Both bridges reported unbound before activation. Same version file, compiler and flags. The small sample is descriptive. The previous Linux comparison is not pooled with macOS.

| Revision | Stripped bytes | Ready µs in run order | RSS KiB in run order | Median µs / KiB |
| --- | ---: | --- | --- | --- |
| ACP18 cb5c6d2c | 25,103,568 | 26080, 26920, 26077, 27459, 24747 | 15152, 15344, 15152, 15480, 15172 | 26080 / 15172 |
| Local candidate | 25,133,248 | 24429, 23844, 25803, 23690, 23806 | 15636, 15064, 15468, 15264, 15136 | 23844 / 15264 |

### Constrained memory and link tests

Three separate one-thread runs used Go’s 32 MiB soft memory target on the Mac. These included 1,000-option decoding, the terminal flood and both million-event workloads. After forced collection, the Go test process heap ranged from 3,563,608 to 3,567,496 bytes near 100,000 rows. At 500,096 and 1,000,000 rows it ranged from 3,341,128 to 3,341,480 bytes and was unchanged between those two samples in each run. This measures the pager harness under a soft limit, not process RSS, phone memory pressure or a guaranteed ceiling.

The existing [Device Link scheduler test](../../../agy_ide_bridge/pkg/devicelink/scheduler_test.go) measured two local peers per transport. Each sent 512 frames per traffic class alongside transfer, terminal and motion traffic. The four chat event p95 timings were 3.947 and 4.119 ms for QUIC and 4.245 and 4.277 ms for TLS/TCP. The test deliberately used unregistered inert payloads. A refusal proves arrival only. With bulk depth three, control round trips were 619 and 762 µs on QUIC and 307 and 406 µs on TLS/TCP. Real WAN behavior is unknown.

### Device Link and worker regression

A test of the ACP17 and ACP18 boundary reproduced a refused send consuming its dedicated worker. After the parent reviewed the worker, a Device Link writer became active. Host submission correctly refused the competing send, but the assignment record and capture had already been allocated. Reopened the assignment admission check. Both review and start now require an unshared worker before saving a record. Sharing invalidates a prior worker review, including after the share is withdrawn. The permanent regression checks that the rejected operation creates no assignment, receipt or turn, then reuses the same worker after a fresh review. The focused race-enabled regression and two existing neighboring scenarios passed three times each.

A second trace detached and reattached one live owner 100 times during a pending permission. The initial v2 test peer omitted the required command working directory. The bridge rejected the malformed subject and the first three test repetitions timed out waiting for an approval that should never have appeared. Repaired the fixture to send its session directory and a requires-action update. Kept a negative missing-directory check. Three race-enabled repetitions per version retained one decision, rejected all stale leases, accepted the current answer and prevented duplicate submission.

On the repaired build the same idle comparison gave ACP18 medians 26,897 µs / 15,288 KiB and current 24,967 µs / 15,396 KiB. Inputs in run order were ACP18 72664, 26897, 25620, 26970, 25793 µs and 15156, 15288, 15052, 15456, 15572 KiB. Candidate 24967, 24555, 25944, 25028, 24530 µs and 15148, 15460, 15144, 15396, 15480 KiB. Competing host activity varied.

### Draft clear and reopen race

During another full desktop run 497 cases passed and `AcpSessionsTest.freshDraftDoesNotSendOrLoseFocusPosition` failed. The reader saw a file and tried to open it after a different cache had removed it. Reopened ACP10's read boundary. It now opens the draft directly and treats only a missing file as absence. Other errors still reach recovery. The added regression exercises simultaneous delete, atomic replacement and read, cursor retention, malformed content and final deletion. The old and new draft cases passed five consecutive desktop repetitions.

### Half-hour lifecycle runs

The [first observation file](soak-before.jsonl) predates the linked-worker fix. It contains numbers and stage labels only. One private bridge served 100 sessions over 1,800,002 ms. Each session reviewed a launch, refused untrusted activation, started one inert process, attached again with a new lease and processed one allow, one rejection and one cancellation. Duplicate submissions were refused. Each terminal state matched its receipt. At all five observation points per session one direct child was present. After every stop and at the end of the run there was no child. These are sampled observations rather than continuous process tracing.

| Run | Dialect | Sessions | Ready p50 / p95 ms | Bridge maximum KiB | Worker maximum KiB |
| --- | --- | ---: | ---: | ---: | ---: |
| Before | v1 | 50 | 188 / 347 | 21332 | 15868 |
| Before | v2 | 50 | 186 / 333 | 21356 | 15612 |
| Repaired | v1 | 50 | 186 / 268 | 21664 | 15388 |
| Repaired | v2 | 50 | 180.5 / 290 | 21472 | 15688 |

The first run started at 16,444 KiB and ended at 20,316 KiB bridge RSS. Median post-stop RSS by quarter was 18,972, 20,380, 21,156 and 19,624 KiB. These measurements include other build activity on the same host. No release performance threshold was agreed, and this workload does not measure phone battery or UI rendering.

The [repaired bridge run](soak-after.jsonl) completed another 100 sessions over 1,800,005 ms. The same worker-count and receipt assertions passed. RSS started at 16,116 KiB and ended at 20,608 KiB, with post-stop quarterly medians of 19,288, 19,492, 21,156, 21,048 KiB. The two runs overlap for part of the observation period. Do not infer a causal latency change or a long-term memory ceiling.

After both fixes Android passed 393 selected tests including 96 ACP. Desktop passed 499 tests including 109 ACP. The full tagged bridge suite passed 535 with three skips, and the separate race selection passed 275 with one skip before the additional reconnect fixture. See [the execution log](../EVIDENCE.md#acp22) for failures, repeats and exact exclusions.

### Deployment holds

Physical Android including ARM64, x86_64 and 32-bit remote-only, Termux and chroot, macOS Apple Silicon, Windows, Linux glibc and musl, headless, real mixed-device links, thermal and battery data, actual storage exhaustion, vendor package trials and accessibility remain unqualified. Intel macOS has only the offline observations above. Preserve the existing native adapters. Keep v2 opt-in and draft operations disabled. Reopen the responsible phase if an authorized live trial exposes a discrepancy. No signed release or 99% claim.
