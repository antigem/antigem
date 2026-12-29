# ACP release holds and recovery

[Decision record](README.md) · [App notice](PRIVACY.md) · [Operator security reporting](../../../SECURITY.md)

## Stop new work

A release hold can only refuse work. It cannot enable a profile, grant a tool, sign in, change a peer grant, resolve a receipt or approve an installation. This is a host-operator control on the existing bridge. There is no remote hold setter. The app does not write the bridge environment.

1. Identify the affected host, profile, source, agent release, transport and channel. Keep the affected cohort out of distribution. Notify owners of running jobs. Review pending approvals, terminals, receipts and external work before stopping a service.
2. For a single managed installation, choose **Disable**. Keep existing processes under observation. A tested unaffected previous build can be selected with **Roll back** after reviewing the target. Removal waits for leases to close.
3. An operator controlling the bridge environment can set `ANTIGEM_ACP_HOLD` before starting that bridge. An environment change normally requires a coordinated restart. It does not remotely stop already deployed copies. For a phone-managed environment without operator access use the managed controls and withhold the affected client build. Do not enter a hold in an agent profile.
4. For preview-only withdrawal, set `ANTIGEM_ACP_DISABLE_PREVIEW=1` on that host. This stops new v2-only and v2-preferred reviews. Existing history remains independently readable. Offer an explicitly selected v1 profile if compatible.
5. Recheck decisions and unapplied receipts on the original target. Only lift the hold after the defect owner and release reviewer have repeated the affected checks with the replacement. Select a new review. Lifting a hold is not authorization to replay work.

### Rule format

The hold is a bounded JSON array of at most 64 rules and 16 KiB. An absent or empty value or an empty array sets no additional restrictions. Malformed JSON, unknown fields and unsupported operations hold new admissions. Each object has an `operation` of `install`, `launch` or `all`. Optional selectors are exact, case-sensitive matches. All supplied selectors in one rule must match. Any matching rule denies the action. The examples below are inactive.

| Intent | One rule inside the array |
| --- | --- |
| Hold this host | `{"operation":"all"}` |
| Hold new managed installation work | `{"operation":"install"}` |
| Hold new stdio agent launches | `{"operation":"launch","transport":"stdio"}` |
| Hold a profile | `{"operation":"all","profile":"profile-id"}` |
| Hold an origin | `{"operation":"all","origin":"https://example.invalid/registry.json"}` |
| Hold one published release | `{"operation":"all","origin":"https://example.invalid/registry.json","id":"example","version":"1.2.3"}` |

An ID needs its origin. A version needs both. Transport applies to launches and only stdio is recognized. The managed store checks its recorded source independently of later request metadata, including a lease for a connection test. A different source in a follow-up request does not replace the stored identity. Protect the manifest on disk. New reviews and admission are separate checks. The private terminal sign-in process has its own admission check. Inspection, stopping, cancellation, verification, disabling and cleanup retain their existing checks. No action overrides a live lease.

Manually selected programs can lack reliable publisher metadata. An origin rule cannot identify every copy of an executable. Use profile or host scope for those cases. This mechanism is not a sandbox or a substitute for OS controls. A provider or already running external program may continue independently.

## Reconcile and restore

1. Record the last confirmed release, exact host and non-sensitive state categories. Keep the previous verified package and a **closed, separate backup** of its data. Never copy an open SQLite database or overwrite the only newer copy. Preserve user projects independently.
2. If a launch, activation, send, write, delete or stop was interrupted, inspect the original receipt, session and disk state. Treat a missing decision or response as uncertain. A restarted host invalidates earlier viewer capabilities. Do not automatically reconnect to another account or issue an identical prompt.
3. Restore only into a separate compatible data area. For a managed package, verify the retained version and its dependencies before changing the pointer. An interrupted activation must leave the earlier active pointer in place. Keep live leases until work is finished. Avoid removing an external installation.
4. Open local history read-only first. Check queued text, attachments, controls, account scope, draft selection and checkpoints. Re-authorize only the needed services. A newer profile format must be left intact. **Restore previous** applies to a damaged compatible profile and retains the damaged bytes separately.
5. Test a disposable v1 chat, then opt-in preview independently. A failed cohort stays held. For an installed downgrade, have the user perform the approved install on a separate test target and restore the matching closed backup. Do not recommend an in-place downgrade of live data.

### User recovery notice for an affected deployment

> New ACP operations for the affected release are paused. Check the original host for active sessions and remaining commands. A missing reply does not mean work stopped. Keep your drafts and saved history. Check the last request before sending again. Use a previously verified release only after reviewing the account, project and pending changes. Contact the operator if your original session is unavailable.

This is a draft notice. No notification or external message has been sent.
