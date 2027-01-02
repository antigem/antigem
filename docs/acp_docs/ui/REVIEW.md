# Migration and design review

[Overview](README.md) · [Screens](SCREENS.md) · [Journeys](JOURNEYS.md) · **Review**

This is the design handoff. The observations come from the current source and design guides. The proposed screens have not been implemented or tested.

## Why the current UI feels like a separate app

| Observed behavior | Consequence | Design decision |
| --- | --- | --- |
| [Agents directory](../../../app/src/main/java/ai/antigem/ui/settings/home/SettingsDirectories.kt) adds one generic ACP link beside native agents. [ACP Settings](../../../app/src/main/java/ai/antigem/ui/settings/agents/AcpSettingsPage.kt) separately lists saved configurations and opens several local overlays. | To find Cursor the user must first know how it was integrated. | Give each saved agent a stable destination in the existing Agents directory. Keep one Add agent entry and one Manage agents list. |
| [Catalog](../../../app/src/main/java/ai/antigem/ui/chat/AcpBrowser.kt) holds seven views in a dialog. [Profile editor](../../../app/src/main/java/ai/antigem/ui/chat/AcpProfileEditor.kt) holds its own sections in another. | Full tasks inherit dialog sizing, changing titles and separate Back behavior. The Settings route does not describe the visible page. | Promote the actual tasks to [Settings destinations](../../../app/src/main/java/ai/antigem/ui/settings/navigation/SettingsRoute.kt). Preserve the caller, query, draft and scroll anchor. |
| [Termux installation](../../../app/src/main/java/ai/antigem/ui/settings/agents/TermuxAgentControls.kt) accepts a typed absolute archive path. | Users with a file in Downloads still need to understand private storage paths. | Use the system file chooser and a version-specific file review. Provide manual entry as an alternative. |
| [Expanded picker](../../../app/src/main/java/ai/antigem/ui/components/AgentPicker.kt) and [compact picker](../../../app/src/main/java/ai/antigem/ui/components/CompactAgentPicker.kt) mark individual ACP choices unselected. The setup action receives the generic selected state. | The agent a user chose lacks a reliable visible checkmark. | Track selection by saved entry ID. Add agent is an action and can never appear selected. |
| [Quick launch](../../../app/src/main/java/ai/antigem/ui/chat/AcpPicker.kt) opens the same profile dialog used for editing. | Routine selection shows configuration and startup UI before a conversation exists. | New Chat owns the pending selection. Reuse the existing [agent setup prompt](../../../app/src/main/java/ai/antigem/ui/agents/AgentStatusUi.kt) for the next required action. |
| [Session actions](../../../app/src/main/java/ai/antigem/ui/chat/AcpHistoryDialogs.kt) and [live controls](../../../app/src/main/java/ai/antigem/ui/chat/AcpSettingsDialog.kt) put frequent options beside specialist features. | Changing a model requires learning a second menu. | Put common options in the ordinary composer. Long-tail actions go to Chat details or agent settings. |
| [MCP setup](../../../app/src/main/java/ai/antigem/ui/chat/AcpMcpUi.kt) is session-oriented. The [skill client](../../../app/src/main/java/ai/antigem/data/skills/AgentSkillsClient.kt) requires a specific profile and workspace for ACP. | A generic ACP entry cannot choose a safe destination for every tool. | Separate tool configuration from live consent. Reuse agent-specific managers only with a verified target and supported operation. |

## Where every existing entry point goes

| Current entry | New home |
| --- | --- |
| Settings → Agents → ACP | Agents directory. Preserve old links and search terms. A legacy catalog shortcut opens Add agent directly. |
| ACP setup in the New Chat picker | Add agent action, with the current draft as caller |
| Browse, This phone, All, search and filters | Add agent and its Filters page |
| Bookmarks, recent entries, comparisons, sources, manual listings and offline example | Add agent toolbar destinations. Opening the app never runs the example. |
| Use an installed agent | Add custom agent or **Use installed version** on a recognized listing |
| Profiles, saved drafts, imports and revisions | Named agent pages, Manage agents → Installations, Add agent → Import configuration and Advanced → Previous versions |
| Installation, activation, release hold and rollback | Installation page for setup and Agent updates for ongoing maintenance |
| Manage agents, picker membership | One persistent local preference with two synchronized controls |
| Session display | Chat & navigation, with plain descriptions of the existing scope |
| Manage local history, hidden chats and storage | Chat history and its storage controls |
| Agent history, resume and branching | Scoped history in the drawer, with actions on the selected conversation |
| Settings, options and advertised commands in chat | Composer controls, slash menu and Chat details → Session settings |
| Attach link and media review | Existing attachment selector and a full-screen review for complex previews |
| File access, running commands, tool requests and MCP services | Relevant activity card or Chat details → Tools and requests |
| Specialists, child sessions, assignments and Apps access | Chat details → Participants, Assignments or App access, where available |
| Device Link connection and conversation sharing | Connections for device management and Chat details → Share for a specific conversation |
| Compatibility, diagnostics, support summary and recovery | Agent → Advanced → Diagnostics and contextual links beside actual errors |
| Close session | Chat details, with a short confirmation describing the effect |

## Which surface to use

| Interaction | Surface |
| --- | --- |
| Browse, edit, compare, inspect output, examine a diff, manage multiple tools or follow a task over time | A full-screen destination with the ordinary header, scroll and Back behavior |
| Select one of a few values | Existing anchored menu or native picker. Selecting a value returns immediately. |
| Choose a file or folder | Android’s picker or AntiGem’s existing project picker, scoped to the correct device |
| Prepare a connection, validate a field, recover from an error or wait for an operation | Inline in the relevant page, field or chat. Show only the stage that matters. |
| Review a program or several permissions | Inline summary with a full-screen detail page. Keep consequential decisions explicit. |
| Confirm irreversible removal, close an active session or discard unsaved changes | A single short confirmation with scope and consequences. No additional navigation inside. |

Do not convert every existing dialog to a nearly full-screen dialog. Use the actual app navigation and page surface. The Settings route remains the owner while its subpage is visible. Each screen has one header, one vertical scrolling region and one active Back handler.

## Visual contract

Follow [Settings design](../../eta_ui_guide/08-settings/design.md), [Agents and extensions](../../eta_ui_guide/08-settings/agents.md), [setup](../../eta_ui_guide/08-settings/setup.md) and [Back navigation](../../eta_ui_guide/08-settings/navigation.md).

- **Settings.** Reuse the home surface, shared card fill and dividers. Use 16 dp side gutters once, 12 dp between groups, 16 dp outer corners, plain 24 dp outline icons, minimum 52 dp navigation rows and 48 dp touch targets. Use title-only links with mirrored chevrons. No pill badges, metadata or trailing switches on navigation links.
- **Information.** Put version, host and state on the agent identity record. Put errors beside the failed operation. Keep search context in search. Group short forms, action buttons and standalone settings in the same shared cards. Long technical values wrap and remain selectable.
- **Small screens.** The focused field and corrective action scroll above the keyboard. On a short screen collapse optional details before sacrificing the current task. No horizontally scrolling row of required actions. Large fonts increase row height. No clipped program names.
- **Wide screens.** Use the existing Settings wide layout. A selected detail may share space with its directory. Avoid stretching text fields or adding a second modal shell. The same route and history work in narrow floating windows.
- **Chat.** Match the pinned [Eta picker](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt), [empty chat](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt) and [input](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt) reference by Mangi-11, GPL-3.0. Keep AntiGem’s project selector, both agent pickers, taller input and existing chat typography. Use the measured empty area above the composer for inline actions. No additional floating setup surface.
- **Accessibility.** Announce the selected agent by its actual name. Describe state without relying on color. Announce a changed step once. Preserve focus through progress changes. Restore the invoking row on Back. Support keyboard activation, TalkBack, RTL, reduced motion and high contrast.

## Back, restoration and scope

| Arrival | Back or completion |
| --- | --- |
| Catalog search → listing → package details | Return to the listing, then the same filtered results and scroll position. |
| Agent → tools → server editor → prerequisite setup | Return to the same server draft, project and field. Recheck only the missing prerequisite. |
| Extensions → Agent tools → named agent → Skills | Return through the agent chooser to Extensions. No detour through the Agents root. |
| New Chat → Add agent → installation | Cancel returns to the untouched draft. Return to chat removes completed setup steps from Back history. |
| Conversation → agent settings → project editor | Return to the original conversation and scroll position. Changing defaults never retargets a running session. |
| Search result → permission control | Return to the original search query and results. If several agents qualify, choose one before editing. |
| Rotation, keyboard open, multi-window or background | Restore the visible task by stable identity. Keep safe edits, selection and scroll position. Reattach to the original operation if it still exists. Never launch twice. |
| App process lost | Restore safe navigation and recoverable drafts. Reconcile the live operation. Discard one-time approvals, temporary credential input and expired capability checks. |
| Same setting edited from two windows | Detect the newer revision. Offer Reload or Save a copy. Preserve the user’s pending edits until they choose. |
| Agent was hidden, deleted or its host changed | Recheck availability. Offer the matching saved entry, Manage agents or the retained transcript, depending on context. Never open a different agent with the same display name. |

## What can be reused and what needs design work

**Use the existing services.** Keep the Go bridge responsible for the actual program, host checks, approvals, installation, session and tool grants. Keep shared Kotlin responsible for existing profile identity, capability observations and conversation state. Android owns its navigation, system file picker, keyboard, insets and local preferences. This plan changes presentation and identifies missing behavior. It introduces no new connection modes.

| Work | Existing foundation | Gap to resolve before shipping |
| --- | --- | --- |
| Real Settings destinations | Agent-specific routes, shared cards and search | Carry the saved agent ID and originating visit into every page. The generic ACP enum alone cannot select the right entry. |
| Direct catalog and installation | Catalog, package plans, local helpers and existing checks | Retain one operation across page changes, select a local file without typing its path, reconcile interrupted work. |
| Selection without a popup | Native chat frame, draft preservation, ACP launch review | Represent a pending named agent before a live chat exists. Bind each callback to that choice. Never send to the old agent. |
| Project defaults | Existing fixed folders and project presets | Resolve “Current project” safely per chat. Keep all existing fixed-folder entries unchanged. |
| MCP management | Existing declarations, service checks and per-session grants | Add a named agent’s saved preferences only where storage and scope are supported. Keep secrets and grants separate. |
| Skills and plugins | Existing native manager pages | Establish where each supported agent reads files, what can be edited, how changes are applied and which workspace owns them. Unsupported agents receive no fictitious manager. |

**Availability.** The proposed first client is Android with local Termux. Local preferences include display, bookmarks and picker membership. Agent defaults belong to the saved entry. Binaries and runtime operations belong to the selected host and environment. Folder choices and skills can be project-specific. Account-scoped model choices and live tool approvals stay within their actual owner. Apply the same [support rules](../../multiplatform_guide/SETTINGS.md) to the screen, search, restore, shortcut, Jarvis and MCP. Preserve existing desktop, Ubuntu, chroot, connected PC and remote limitations. An unavailable remote destination must never fall back to installing on the phone.

**Search and migration.** Preserve stored IDs, names, private files, active versions, picker choices, projects, grants and conversations with their existing expiry and scope. Never duplicate a configuration because its UI moved. Keep shortcuts and old route aliases working. Tag static settings where the controls appear. Dynamic agent names, user records and secrets stay out of the generated index. Update the guide, breadcrumbs and ownership record with implementation. Leave generated assets untouched.

## Proposed delivery order

Keep each change usable on its own. A moved action retains its original entry point until the new destination and Back path work together.

| Order | Deliverable | What must be visible before moving on |
| --- | --- | --- |
| 1 | Agent identity and navigation | An existing Cursor entry opens from Settings by name. Duplicate entries remain distinct. Back and search return correctly. No file migration is necessary just to show the new directory. |
| 2 | New Chat and the picker | Both layouts mark the exact selected entry. A draft survives selection, cancellation and a failed check. No editor or progress window appears. Required review stays inline. |
| 3 | Catalog and custom command | Both entry points share one searchable full-screen list. A simple command can be saved on one form. Imported entries and missing files have a clear destination. |
| 4 | Installation and updates | One ordinary package, one prepared command and the Cursor archive route are complete from selection through return to chat. A stopped operation is recoverable from the same place. |
| 5 | Agent-specific defaults and tools | Common settings open directly from the named agent. A supported MCP service can be configured and revoked. Skills and plugins appear only for proven integrations. |
| 6 | Secondary workflows and old routes | History, file review, tasks, sharing, storage, diagnostics, release recovery and old shortcuts remain reachable. Remove obsolete dialog paths only after their replacements are accounted for. |

## Acceptance walkthroughs

These are future checks. No test or build was run for this design. Use the same task on the old and proposed flows. Record taps, interrupted tasks, forced detours, wrong destinations, lost drafts and requests for help. An improvement in tap count cannot justify losing consent or misdirecting a request.

| Give the user this task | Pass condition |
| --- | --- |
| “Find Cursor’s settings.” | From Agents, one tap opens Cursor. The user never needs the term ACP. |
| “Add a program you already use.” | One form from Add custom agent. No mandatory JSON, second profile editor or activation of a user-owned binary. |
| “Add Cursor from a file in Downloads.” | The user can identify the required version and select the file without typing a path. A wrong version is explained before extraction. |
| “Open a new chat with Cursor.” | One selection changes the active agent. Zero setup, spinner or success dialogs. If approval is required, its consequence and action are visible inside chat. |
| “Choose between two copies of the same agent.” | Both layouts identify the exact selection by a distinct name and accessible checked state. Editing one leaves the other unchanged. |
| “Switch agents while you have an unsent message.” | Text, selection and attachment choices survive. A delayed result from the old agent cannot take over the chat. |
| “Fix a missing folder and continue.” | One contextual action opens the correct picker. Returning restores the same message under the same agent. |
| “Use a different model for this conversation.” | The control is beside the composer. The change has no effect on future defaults unless explicitly saved. |
| “Give one tool to this chat, then revoke it.” | The user can identify the receiving agent, tool and duration. The grant ends without deleting the server record. |
| “Install a skill for just this project.” | Only the selected supported project changes. With no supported manager, the UI offers no fake success. |
| “Stop an install, come back later, then try again.” | The original job or its actual final state is shown. No duplicate work or lost last-good installation. |
| “Hide Cursor, then recover a previous conversation.” | Cursor disappears from New Chat. Its transcript and settings remain reachable. |
| “Read an agent error and decide what to do.” | The failed action and a relevant correction are visible without opening diagnostics. An uncertain send cannot be silently repeated. |

Repeat the main journeys with no external entries, one entry, duplicate names, many entries, a missing host, a changed project and an outdated saved command. Review narrow portrait, landscape with keyboard, floating window and wide layouts in light, dark, pure black and dynamic color. Cover large text, TalkBack, keyboard focus, RTL and reduced motion. Compare native agents before and after. Existing [recovery cases](../RECOVERY.md) remain the detailed inventory for rare failures.

**Evidence standard.** A saved configuration, installed package, successful protocol check, opened session and completed provider response are distinct observations. Report the highest step actually reached. Keep optional provider activity outside a visual usability trial unless specifically authorized.
