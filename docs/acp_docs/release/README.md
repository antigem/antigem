# ACP23 release review · 29 December 2026

**Decision: withhold every package and feature cohort.** This record contains engineering evidence for a local development candidate. No reviewer has signed a target. No release version, publication job, update feed, installed application or signing material was changed. Distribution requires a separate owner instruction.

[Input freeze](inputs.json) · [Notice inventory](go-notices.tsv) · [Privacy notice](PRIVACY.md) · [Hold and recovery procedure](OPERATIONS.md) · [Qualification](../qualification/README.md) · [Outstanding requirements](../PROGRESS.md)

## What is frozen

The baseline is `047ad4bd` plus the local ACP21–23 work. The [input manifest](inputs.json) identifies the working sources by group digest, so the commit name alone cannot reproduce this candidate. It records the declared versions and inputs of the public release workflow without executing the workflow.

| Input | Recorded value |
| --- | --- |
| Version chosen by highest existing code | 3.0.0-beta.9, code 180, beta channel. This is a build input only. |
| Local host | Go 1.27.5, darwin/amd64, CGO disabled for the test bridge |
| Clients | JDK 21, Gradle 9.6.1, Kotlin 2.5.0, AGP 9.5.1, NDK 27.1.12297006, Compose BOM 2026.11.01, Compose Desktop 1.13.0, Wire 7.0.4, OkHttp 4.12.0 |
| Contract and data | Bridge contract, profile, profile envelope, catalog, identity, thread, receipts, reports and managed store at version 1 |
| Wire | schema-v1.39.1 and schema-v2.0.0-beta.9 with independent locked overlays. All eight digests are in the manifest. |
| Catalog | Original bundled registry 1.0.0 and the separate 61-entry directory. The three newer public releases in ACP22 were not promoted. |
| Local test bridge | 25,145,808 bytes, SHA-256 `6f09fb2768752cda290ca59990f498f1fd3a803655f810782c621df99a116ae8`. Unsigned fixture, never a distribution artifact. |

The source freeze covers the selected production Go and Kotlin/Java source groups, build scripts, catalog resources, language file, guide, schema lock, dependency declarations and notice inputs. It does not substitute for a per-package resolved dependency graph, signing identity, notarization, provenance or redistribution review. A mutable path or another build of the same version is not proof of the same bytes.

The app includes its [project license](../../../LICENSE), [registry notice](../../../app/src/main/resources/ai/antigem/acp/ORIGIN.txt) and [registry license](../../../app/src/main/resources/ai/antigem/acp/LICENSE-ACP-Registry). The [schema inputs and license](../../../scripts/acp/spec/README.md) remain in the offline tools. The [Go notice inventory](go-notices.tsv) records 65 local license and notice file digests for 35 declared bridge modules and two test-only SDK modules. It records the existing module checksums. It is an inventory, not legal clearance. Verify notices for the actual packaged binaries, JVM, native components, fonts, network components and any installation payload. Distribution of an agent requires its own terms and provenance review.

### Test and review scope

Android JVM ran 395 selected tests including 98 ACP cases. Desktop ran 501 tests including 111 ACP cases. Both runs had zero failures and skips. Full Go regression with the pressure tag passed 540 cases and skipped the Linux-only operator and two external Codex cases. The final race run passed 283 cases with one Linux-only skip. Earlier unrelated Android failures and the missing live evidence remain open in the [execution record](../EVIDENCE.md#acp19-resumed-on-intel-macos). A pass in a covered scenario never grants release approval.

## Independent release decisions

The [target records](inputs.json) each contain a pending reason, blank reviewer and signature, and seven independent decisions. The Linux musl and Windows ARM64 rows are eligibility questions. Their presence does not promise shipping targets. Client and execution host are distinct. Remote-only Android has no local full-bridge claim.

| Area | Local behavior | Decision and missing evidence |
| --- | --- | --- |
| v1 | Default for a new profile, still requires review | Withhold. Real host and provider operation matrix, installed upgrades, security and accessibility reviews pending |
| v2 Preview | Explicit selection, independently removable | Withhold. Keep preview designation, verify future upstream status and complete insertion and replay evidence |
| Experimental | No new draft operation is enabled | Withhold. Each capability needs its own reviewed semantics and negative tests |
| Vendor displays | Two scalar types after review in the local inspector | No execution grant. Verify accessibility and expiry on real targets |
| Managed installation | Explicit per-release staging, verification, activation and retained leases | Withhold. Publisher, terms, actual packages and rollback on each host pending |
| Device Link and headless | Existing operation grants and private console | Withhold. Real network, operator recovery and [Device Link release gates](../../multiplatform_guide/RELEASE.md) pending |
| App callers | Separate session and assignment authorization | Withhold. Real Teams, Jarvis and device workflows pending. No new native or Rust integration claim |
| Public distribution | No publishing control in the review scripts | Withhold. No authorized cohort, signatures or owner approval |

The current local gate is conservative. It does not remotely disable existing installations or change any release channel.

## Rollback rehearsal

1. **Native data and migration.** The shared Kotlin closed-copy test starts with native JSON, a draft and Codex queue. On another copy it adds a v1 owner, a pending receipt, a checkpoint, a held queued item and an opt-in preview profile with the same peer ID. It removes the preview profile and restores a separate closed backup. The original, backup and candidate files retain their expected bytes and identities.
2. **Future format.** The profile test rejects a newer envelope, an unfamiliar envelope field and an incompatible document. The newer profile stays untouched even when an older revision is readable. A truncated compatible copy still has the separate damaged-data recovery test.
3. **Installation.** Private mock artifacts exercise incomplete staging, replacement, previous activation, a denied downgrade to an altered build, locked leases and interrupted removal. A held build cannot be acquired, activated, rolled back to or leased for a test. An unaffected verified version can still be selected. No publisher package was installed.
4. **Bridge restart.** The [executable rehearsal](../../../scripts/acp/rollback.py) uses a prior ACP18 bridge and the candidate. It stops during permission review, checks the old viewer is stale, verifies the original unconfirmed receipt and duplicate refusal, and tests preview withdrawal. A second restart holds both versions. Lifting the hold preserves the receipt and permits a newly reviewed preview session. Running the prior bridge on a separate rollback copy leaves both the newer state and the frozen old data unchanged.
5. **Still required.** Rehearse a real pre-ACP installation upgrade, user-visible interruption and notification, provider login, package or adapter change, previous app on a separate compatible backup and removal on every proposed deployment. The app owner performs installs. Preserve the failure record and the independent downgrade copy. Stop before any unapproved live operation.

## Ownership and escalation

Roles below identify who must review each area. No person or approval is inferred. The release owner records the assigned reviewer and dated decision per target in the signed record outside this unsigned snapshot.

| Defect or event | Responsible role | Reopen and repeat |
| --- | --- | --- |
| Registry, source identity, package integrity or license | Catalog and packaging maintainer | ACP06–08 and affected target installation and removal |
| Unknown dialect, capability, callback, receipt or stale generation | Bridge protocol maintainer | ACP02–05, ACP09–15 and ACP20 for the affected version |
| Draft clear/read race, unknown profile format, restore or queue loss | Client storage maintainer | ACP01, ACP07, ACP10, ACP19 and ACP21. Preserve both snapshots before reproducing |
| Worker consumed after denied sharing, report routing, approval or Device Link ownership | Bridge and Device Link maintainers jointly | ACP13, ACP16–19 and ACP22. Check both races and a fresh review after withdrawal |
| Missing Codex or OpenCode recordings | Native adapter test maintainer | Restore authorized sanitized fixtures privately and repeat Android regressions |
| Inaccessible controls, missing help, failed task or disputed billing | Client UX and provider integration owners | ACP21–22. Keep the task and cohort in the denominator |
| Credential exposure, unauthorized action or data loss | Security lead and release owner | Halt affected releases immediately. Follow [private reporting](../../../SECURITY.md), reconcile state and require independent retest |
| Installed update, signature, packaging or downgrade failure | Release engineering owner for that OS | ACP23 and the corresponding platform release ledger |

### Review cadence and promotion

- **Before every candidate and after a relevant change**, compare locked schema and method files, separately review normative wording, inspect release notes, catalog differences, runtime dependencies, upstream advisories and license changes. Invalidate the affected observations if any source, package, role, policy or artifact changes.
- **Weekly during active rollout**, the protocol owner checks upstream version status and SDK changes. The catalog owner reviews additions, removals, mutable artifacts and publisher changes. The release owner records the next review date. Proposed first check is 5 January 2027. No background job is scheduled.
- **On an advisory or user report**, triage affected builds privately, stop new exposure by the narrowest reliable hold and preserve evidence. If the source cannot be isolated, hold the host or cohort. Notify affected users only after authorized review, using the [draft notice](OPERATIONS.md#user-recovery-notice-for-an-affected-deployment). Rotate affected credentials at the issuer when necessary.
- **Progression requires explicit decisions** for internal testing, then a small opt-in cohort and finally any broader channel. At every step require a named approver, a closed backup, verified artifact, explicit cohort and agreed rollback thresholds. A permission failure, lost data, unresolved reproducible regression, unreviewed advisory or missing mandatory evidence blocks promotion. Do not pool away a failing host. No step automatically enables another dialect, package source or target.
- **After a hold**, rerun the exact failing case and neighboring authorization, interruption, restore and performance cases. Preserve the earlier failure. Publish only the reviewed version and target after independent sign-off and a separate distribution instruction.

## Lifecycle and memory review

The [first rollout sample](soak-controls.jsonl) used the hold-enabled bridge before the separate terminal sign-in check was added. Its local binary digest was `25e1e9f7ab12b5c2d654a7f2e23b33f4a5d023704441bdec91858ae8e35e7dfa`. It completed 100 alternating sessions and 300 synthetic turns over 1,800,000 ms. The median/p95 readiness values were 190/309 ms for v1 and 188.5/330 ms for preview. Worker counts returned to zero after every stop. Post-stop median bridge RSS by quarter was 18,340, 19,080, 20,440 and 21,492 KiB. This upward trend prompted a comparison with the ACP18 predecessor.

### Rapid-cycle comparison

Ran the same disposable lifecycle without spacing for 200 sessions per process. Three pairs in A/B, B/A, A/B order used the same Mac, build flags and app version. A is the ACP18 predecessor and B is the frozen candidate with the private terminal gate. Other host activity included the timed run. All 1,200 rapid-cycle sessions completed. Every stop check had zero remaining direct workers. Measurements are KiB. The last two columns are medians of post-stop samples in each indicated interval.

| Build and pair | Before review | After 200 | Growth | Sessions 1–25 | Sessions 176–200 |
| --- | ---: | ---: | ---: | ---: | ---: |
| A1 | 16412 | 25436 | 9024 | 22656 | 25384 |
| B1 | 16332 | 25296 | 8964 | 22700 | 25284 |
| B2 | 15876 | 25060 | 9184 | 22920 | 25052 |
| A2 | 15976 | 25240 | 9264 | 22228 | 25200 |
| A3 | 16120 | 25184 | 9064 | 22644 | 25128 |
| B3 | 16104 | 25560 | 9456 | 22428 | 25508 |

Median growth was 9,064 KiB for A and 9,184 KiB for B. The observed ranges overlap. The three pairs provide no reliable estimate of long-term process limits or hardware effects. Keep the performance gate open. The bridge maintainer should separate allocator retention, database cache, session history and process ownership in a matched longer trial. Preserve the earlier observations. Do not promote a build based only on a stable worker count.

### Frozen bridge confirmation

The [exact frozen test bridge](soak-final.jsonl) completed a further 100 alternating sessions and 300 turns in 1,800,002 ms. Each cycle observed one worker while active and none after stopping. Initial and final bridge RSS were 16,268 and 21,600 KiB. The 50 v1 sessions had median/p95 readiness of 184.5/276 ms and peaks of 21,596 KiB bridge and 15,452 KiB worker. The 50 preview sessions had 185/331 ms readiness and peaks of 21,600 KiB bridge and 15,436 KiB worker. The workload used the private bundled example, never a paid inference endpoint. These observations leave the deployment holds in force.
