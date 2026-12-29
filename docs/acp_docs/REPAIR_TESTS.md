# ACP21 repair evidence

[Recovery requirements](RECOVERY.md) · [Android and desktop checks](../../app/src/test/java/ai/antigem/data/agent/acp/AcpRecoveryTest.kt) · [Acceptance](ACCEPTANCE.md#usability)

The shared fault-injection test sends one code from each row through the profile editor's failure handler. For each it checks the selected recommendation, lookup by code and by title, original draft and context, absence of a new review and redaction of the support summary. This checks presentation and recovery routing. A host failure has additional effects. The table names separate automated coverage for those effects and the gap to a complete journey.

The two client test trees share [these Kotlin fixtures](../../app/src/test/java/ai/antigem/data/agent/acp). The opaque host boundary uses [the bridge suite](../../agy_ide_bridge/pkg/acp). A fixture name points to a scenario, not a certification of all devices or a live service. See [run results](EVIDENCE.md#acp21) for executions and omissions.

| Case | Additional scripted check | Remaining evidence |
| --- | --- | --- |
| R01 | AcpCatalogTest.conditionalRefreshRollbackAndOfflineRecovery | Captive portal, proxy and certificate UI |
| R02 | AcpCatalogTest.damagedSnapshotsDoNotEraseOtherListsOrOverwritePrivateState | Restore an actual prior catalog |
| R03 | AcpCatalogTest.discoveryDoesNotProbeAndIdsNeverMerge | Publisher review with renamed entry |
| R04 | AcpCatalogTest.onlyExactTargetsAndRuntimesMatch | Actual ABI and runtime matrix |
| R05 | TestPythonMetadataSelection | Missing host prerequisites and runtime setup |
| R06 | TestBoundedResume and TestResumeMustMatchRequestedOffset | Low storage during a real acquisition |
| R07 | TestFailedIntegrityPreservesActive | Publisher and signature review |
| R08 | TestArchiveBoundaries | Host execution restrictions |
| R09 | TestPackageLocksAndIsolation | Real dependency update |
| R10 | TestActivationRecoveryAndLeases | Interrupted real uninstall |
| R11 | TestReviewedBinaryAndGrants | Real upgrade or moved executable |
| R12 | TestProfileLiteralAndOrderedEdits | Windows process launch |
| R13 | TestProfileRejectsAmbiguityAndLeaks | User binding a private alias |
| R14 | TestReplacedAdditionalRootVoidsRestore | Android URI withdrawal and remount |
| R15 | TestAdmissionAndLease | Hung installer and cold device startup |
| R16 | TestMalformedResponseAndOversizedInput and TestFramingAndDiagnosticPrivacy | Operator remediation |
| R17 | TestMandatoryExtensionAndVersionRollback | Real incompatible vendor release |
| R18 | TestAdvertisedOperationRefusedAndOptionRetired | Real lying peer |
| R19 | AcpLoginTest.v1SignsInAndLogsOut | Actual sign-in expiry during a turn |
| R20 | AcpLoginTest.terminalExitRequiresReinitialization | Remote private console |
| R21 | AcpLoginTest.cancelledBrowserNeverOpens | System browser callbacks |
| R22 | AcpLoginTest.v2BrowserApprovalAndExpiryAreBoundToConnection | OS key store and real account switch |
| R23 | TestControlRefreshAndExplicitAcceptance | User finds the changed choice |
| R24 | AcpContentTest.validationAndRecoveryStayLocal | Real document picker |
| R25 | AcpIdentityTest.samePeerDifferentOwners | Physical concurrent reconnect |
| R26 | AcpSessionsTest.noMarkerFreezesTheResult | Real pagination and eviction |
| R27 | AcpSessionsTest.recoveryMarkerDoesNotSettleADifferentAttempt | Process death during upload |
| R28 | TestHeldPromptAcrossEarlierWork | Long provider pause |
| R29 | TestCancellationAndLateAnswers | OS process termination during cancellation |
| R30 | TestSessionEarlyUpdateAndExclusiveWriter | Concurrent device edits |
| R31 | TestDecisionRaceAndCancellation | Two real reviewers |
| R32 | TestFormTypeAndPrivacy | Screen reader review of malformed forms |
| R33 | AcpThreadTest.directThenSwitchReturnAndReadOnlyReopen | Actual quota and provider billing |
| R34 | TestRetainedBoundAndSnapshot | Physical low-memory scroll and stop |
| R35 | AcpFilesTest.bufferChoiceAndConcurrentEditing | Real Android document permissions |
| R36 | TestAtomicTextAndRecovery | Full volume during write |
| R37 | TestTerminalDisconnectStopsCommand | Shell and OS process matrix |
| R38 | TestMCPRejectionCases | Real remote MCP implementation |
| R39 | AcpDeviceLinkTest.twoPrivateOwnersOneShotWriterAndHandoff | LAN and hardware-backed identities |
| R40 | TestRecoveryWindowNeverReissuesAnExpiredTicket | Background and wake behavior |
| R41 | TestConcurrentDecision | Linux operator and handheld reviewer |
| R42 | TestChildBranchesPatchesReplayAndCancel | Provider-specific child termination |
| R43 | TestAssignmentReservesWritableWorkspace | User resolves overlapping workspace |
| R44 | TestAssignmentFiveCompletionsAndReceipts | App upgrade with outstanding returns |
| R45 | TestFaults | Actual refusal, authorization and billing dispute |
| R46 | AcpRecoveryTest.clearingTranscriptKeepsUnsentTextMediaAndUnknownReceipts | Real backup restore across builds |
| R47 | AcpIdentityTest.generationAndRollback | Installed downgrade using separate backup |
| R48 | AcpContentTest.renderingIsInertAndMentionsStayText | User revocation and rotation experience |
| R49 | AcpAndroidAdaptersTest.widgetAndLinksOnlyOpenAReviewedDestination | Home launcher and signed intent on device |
| R50 | AcpRecoveryTest.diagnosticsNeverContactAnOwnerOrChangeDrafts | Independent support review |

## Guided sessions still required

Use a private disposable workspace with dummy data and a pinned build. A participant chooses whether to take part. The observer supplies the goal without explaining the controls. Stop before any real charge, credential entry, external message or destructive action. Discard the workspace at the end. Record only a participant code, first-time or expert experience, build, client, locale, screen size, assistive technology, task code, completion, intervention, elapsed time, backtracks and repair code. Never collect clipboard contents, paths, messages or account identifiers.

1. Ask a first-time participant to find ACP through Settings, identify where a program would run, try the offline example and refuse a request. Ask what could cost money. Confirm the answer matches the selected host.
2. Ask an experienced participant to prepare a second profile, resolve a deliberately missing variable and decline a changed executable. Check that the original profile and draft remain intact.
3. Interrupt a synthetic submission after dispatch. Ask each participant to locate the receipt, explain whether a repeat is safe and preview a support summary without copying it.
4. Repeat the relevant route on a narrow screen, at large font size, in an RTL locale, with keyboard alone and with TalkBack or a desktop screen reader. Record the announced role, state and order of the real controls. Check that Back reaches the original caller and the unsent text remains.
5. Repeat after an upgrade with separate old and new app data. Verify saved history, pending receipts and profile identity before allowing a new launch. Reopen the first incorrect phase for each observed defect.

An automated semantics assertion cannot establish what a person heard or whether they finished unaided. Count these runs separately from release studies.
