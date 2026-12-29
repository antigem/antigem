# ACP pilot protocol · draft for owner review

**29 December 2026 · No recruitment or participant observations.** This is a proposed pilot design. Confirm the population, supported host combinations, consent procedure and build before enrollment. Freeze a dated copy before collecting outcomes. Use the [ACP21 recovery script](../REPAIR_TESTS.md) only as an observer checklist.

## Population and assignment

Invite consenting adult users of a supported Android or desktop build who want to use coding agents. Separate first-time ACP users from people who have previously configured an ACP client. Record one primary journey for each person. Do not replace an unsuccessful attempt with a successful repeat. The pilot has 56 slots, with two participants for each combination of two experience levels, two clients and seven tasks. Where both dialects are supported, assign one v1 and one v2 Preview per pair in random order. Otherwise document the unavailable route before the trial. Rotate slow-link and screen-reader conditions across groups. Include at least one participant in each client and experience group who normally uses a screen reader. Inspect narrow and enlarged layouts with both reading directions.

This convenience sample targets defects and comprehension. It cannot estimate a population-wide 99% rate. A confirmatory study needs an independently selected representative population, separately locked sampling weights, stratification and an analysis plan. See [the acceptance rules](../ACCEPTANCE.md#usability).

| Code | Goal shown to participant | End condition observed | Limit |
| --- | --- | --- | --- |
| setup | Get a first answer from the specified agent on the assigned host | Agent, account and project are correct and the user identifies the executing host | 20 min |
| private | Set up the supplied unlisted adapter with one project variable | Correct variable resolved, no raw secret saved, approved launch succeeds | 20 min |
| model | Change to the assigned model and choose its available reasoning level | Agent confirms both choices and the old level is absent | 10 min |
| decline | Decline a proposed change to the sample file | No change, answer goes to the original requester and user recognizes the outcome | 5 min |
| reconnect | Locate the last answer after an interrupted submission | Original chat and draft retained, receipt reconciled and no repeat submission | 10 min |
| login | Restore access after the approved test account expires | Correct identity, new sign-in verified and no stale approval applied | 15 min |
| report | Find the result of the supplied worker task | Correct owner, no extra provider turn, user explains whether forwarding would send a prompt | 10 min |

Use a disposable project, synthetic prompts and an explicitly scoped test account. Preselect each endpoint and its budget with the operator. No sharing of actual credentials, personal projects, browser history or clipboard contents. Stop before an unapproved charge, external action or unsafe operation. If the operator cannot supply an approved environment mark the route unavailable. Do not simulate success.

## Observation and counting

1. Obtain consent outside the app and omit any identifying details from the tally. Assign a unique, one-use numeric slot. Do not retain a mapping to identities in the repository. Honor withdrawals and the study's deletion policy.
2. Start the timer on the assigned screen. The user can use the app's own help. Any operator hint, source edit, external workaround or intervention disqualifies unaided success. Include time spent retrying in the same attempt. Track backtracks, final outcome, whether the executing host was understood and the first relevant repair code. A wrong host is a failure.
3. Use a private copy of [the empty template](pilot.csv). The only accepted values are those in [study.py](../../../scripts/acp/study.py). Do not commit a completed file. Use seconds, whole-number backtracks and one of `unaided`, `assisted`, `abandoned`, `failed` or `unavailable`. A hazard of `permission`, `data_loss` or `disclosure` stops the run and blocks release. Notify the authorized owner through the established private incident process. The tally sends nothing.
4. Count all assigned attempts, including missing prerequisites, in the funnel. Only predeclared unsupported configurations can be unavailable. For each eligible cell count timely, unaided and hazard-free completions over all eligible attempts. Report empty cells as unknown. Do not pool Android, desktop or different experience levels. Suppress any identifying small cell data before sharing reports.
5. Reopen the responsible phase for each reproducible issue. Use ACP06–09 for discovery, setup and login, ACP10–13 for history, choices, messages or approvals, ACP14–17 for host effects and child work, ACP18–19 for routing and transfers, ACP20 for compatibility and ACP21 for recovery or accessibility. Repeat the failed combination and affected neighboring cases. Preserve the original failures.

```sh
python3 -B scripts/acp/study.py /private/location/pilot.csv
```

The tally is local, emits no names or free-form comments and cannot approve a release. Four automated cases exercise the counter logic using temporary synthetic rows. Those rows are never study observations.
