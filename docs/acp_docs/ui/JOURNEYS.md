# Journeys and exceptions

[Overview](README.md) · [Screens](SCREENS.md) · **Journeys** · [Review](REVIEW.md)

These are proposed behaviors for the redesign. Each journey has an end state the user can recognize. The examples use [known Termux package differences](../qualification/TERMUX.md) to keep the flows realistic. They are design walkthroughs, with no new device results.

## 1. First-time user adds an ordinary package

**Starting in Settings.** Open **Agents → Add agent**. Search for Gemini CLI. The listing already knows which phone and environment are active. Show the matching version and only the missing prerequisites.

1. Tap **Install**. If a shared tool is needed, show exactly what will be added and why. One decision per independent consequence.
2. Stay on the installation page through download, verification and preparation. Each completed step collapses. An operation never opens a new dialog to announce progress.
3. If the manager requires a first execution, show **Run connection check** with the actual target and folder. Offer the current project or an empty folder. If activation is required, show **Activate** in the same action area after success.
4. Show **Show in New Chat** checked before the final save or activation. Apply that visible choice together with completion. Offer **Open chat** or **Agent settings**. Keep any necessary chat launch review inside the chat.

**End state.** One named entry exists in Agents and in both picker layouts. The user has never opened Profiles, edited JSON, entered an executable path or searched for a separate enable checkbox.

**Starting in New Chat.** The same pages open with a return to the original draft. Completing setup selects the new entry when the user chooses **Return to chat**. Back without completing setup leaves the original agent selected. Preserve text, cursor position, compatible attachments, project and keyboard intent.

## 2. Cursor needs an archive

| Moment | What appears | What the user does |
| --- | --- | --- |
| Search for Cursor | One matching listing under **Needs a file**. | Open Cursor. |
| Open listing | The exact release, Linux ARM64, Termux and a short reason the archive is needed. | Choose **Get the matching release** when a trusted source is available, or **Choose archive**. |
| Return from a browser | Same page and version, with **Choose archive** still primary. | Pick the downloaded file using Android’s file picker. |
| Select the wrong file | “This file doesn’t match Cursor 2026.12.23 for Linux ARM64.” | Choose another file. No extracted files from the rejected archive remain active. |
| Select the matching file | File name, origin if known, integrity limitations, destination and extra libraries. | Review, then **Install files**. |
| Finish preparation | A named entry with known startup settings. | Choose the project, complete any required review and open chat. |
| Reopen the listing | **Open agent settings** if configured, **Use installed version** if only files remain. | Reuse the existing installation. |

If the matching release is unavailable, say so on the listing. Never advise using a different version with a pinned template. Do not require users to type Android app paths, extract the archive, set library variables or choose a Node interpreter. Keep a host path option for experienced users and files that Android’s picker cannot see.

## 3. An agent is already installed

**Known program.** A user has OpenCode in AntiGem’s Termux. **Add agent → OpenCode** offers **Use installed version** when the program is detected. Show its resolved location. Populate the known ACP arguments. Keep the native OpenCode entry, projects, settings and history separate. Use **OpenCode (ACP)** only where needed to disambiguate.

**Custom program.** The user chooses **Add custom agent**, supplies the name and command, adds any arguments and saves. Their program is located in the selected environment. If a shell alias or function cannot be resolved, show **Browse** beside the command. For a script, offer an interpreter and a separate script argument. Preserve spaces in paths.

**Same executable, two configurations.** Choose **Duplicate** from the original agent. Suggest an editable name, such as **Cursor · Work**. Show which non-sensitive defaults will copy. Keep the new entry hidden until saved and explicitly enabled. Never infer shared credentials, live access or history from a shared binary. If the program itself shares an account directory, disclose it before use.

**Import.** An invalid configuration highlights the failing field. A duplicate offers **Save as new** and **Compare changes**. Back leaves the existing entry untouched. A portable import with missing secrets or folders remains an unfinished setup.

## 4. Pick an agent and work

| Scenario | Expected experience |
| --- | --- |
| No external agents yet | The existing native picker feels unchanged apart from a single **Add agent** action. No empty ACP category. |
| Choose a ready agent | The checkmark moves to the exact named entry. The project and composer remain in place. No setup or loading window appears. |
| A fresh launch decision is required | The welcome area offers **Start chat** with target and access. **Show details** opens a full page. Back restores the choice. No prompt is sent by approval. |
| Long preparation | A small indicator appears beside the selected name. Keep typing, cancel or switch. Disable sending to the previous agent immediately. |
| Switch twice quickly | Only the final selection owns the editor and next action. Late results cannot change the current agent or open a page. |
| Start typing before preparation finishes | Preserve the draft and selection. Never dispatch on a background transition. If sending is blocked, explain the unmet prerequisite beside Send. |
| Choose a different agent with attachments | Check each item against the new destination. Mark incompatible items and offer removal or a return to the previous agent. No automatic upload. |
| First send fails before acceptance | Keep the unsent message editable. Offer **Retry** when delivery is known to have failed. |
| Delivery becomes uncertain | Keep the original message and agent visible. Offer **Check last request**. No automatic resend, including after a restart. |
| Change model during a chat | Update the visible model after confirmation. Refresh dependent options. Preserve the last accepted choice if rejected. |
| Agent offers no model control | Omit the control. The composer and chat still work. |
| Change a required default that is later unavailable | Show the requested and effective values together. Offer **Use available setting** or **Change default** before sending. |
| Close a chat | Return to the transcript with its read-only state and a clear next action. Opening history never starts a new process by itself. |

## 5. Project selection

**Use current project** is the proposed default for new interactive entries. Existing fixed-folder configurations keep their saved folder. The user can deliberately change this preference in **Projects**.

| Situation | Decision in the UI |
| --- | --- |
| Project selected on the same host | Show its name in the existing project selector. Expand for the exact path. |
| No project selected | Offer **Choose project** and **Create empty folder** where available. Show where the folder will be created. |
| Fixed project differs from the chat | Show both project names before any access. Offer **Use saved project** or **Choose for this chat** when allowed. Keep the saved default unchanged. |
| Selected path is missing or permission was revoked | Offer **Choose folder**. Preserve the old path for reference. Never silently select the home directory. |
| Same folder name on multiple hosts | Show the host and path together. A phone path can’t stand in for a remote path. |
| Change project while a task is running | Keep the task attached to its original project. Offer **New chat in this project**. |

## 6. Tools and actions

**Add one MCP server.** Open **Agents → Cursor → MCP servers → Add server**. Choose the transport and fill in only relevant fields. A validation error stays on the affected field. Save the declaration. A separate connection check discloses network or process activity. When starting a chat with that server, review the actual tools and scope once for that grant. A declined or expired grant leaves the saved declaration intact.

**Change the server while a chat is active.** Mark changed access as needing review. The existing grant cannot silently move to another endpoint. Preserve unaffected servers. If a server is unreachable, offer **Retry server** and **Continue without tools** where allowed. A required tool gets an inline explanation of what cannot proceed.

**Install a project skill.** Open **Skills → Add skill**, choose a supported source, inspect the contents and select the project. Show the destination. If a skill already exists, compare changes before replacement. A project switch during review invalidates that destination. Removing an item names its scope. If no manager exists, do not imply that the skill was installed.

**Respond to a tool request.** A single pending card identifies the requesting agent, action and project. **Review changes** opens the diff. Back keeps the decision pending. A stale file requires a fresh comparison. Multiple requests open a full-screen list ordered by arrival. Returning from a notification lands on the original request exactly once.

**Use a second agent.** Open **Chat details → Participants**. Distinguish the primary agent, one-off recipient, delegated assignment and agent-created child. Show shared context before sending anything. Return to the same thread. Closing the details screen never cancels a worker. Completed reports remain attached to the requesting conversation.

## 7. Install, update and recovery exceptions

| Situation | User-facing state and action |
| --- | --- |
| Offline catalog | Search the saved catalog. Show its last update on the source page. Disable network actions with **Retry**. |
| Catalog source changes or disappears | Keep the last usable snapshot and installed agents. Show the source change in details before any new install. |
| No ARM64 build | Say “No version for this phone.” Offer an existing compatible command if possible. Never show a nonfunctional Install button. |
| Termux needs setup | **Set up Termux** opens the existing environment setup. Back or completion restores the listing and chosen version. |
| Ubuntu is an alternative | Explain its separate installation and shared container on the listing. Change environment only by choice. A failed environment check leaves Termux and existing agents untouched. |
| Multiple supported versions | Recommend the matching reviewed route. Keep alternate versions and preview channels under Other installation methods. |
| Download interrupted | Keep the selected release. Offer Resume only if the partial file and source still match. Otherwise offer **Download again**. |
| Device storage is full | Show required and available space when known. Offer **Manage storage**. Return to the same operation. |
| Another installation is active | **View installation** reopens the actual job. Repeated taps never start duplicate work. |
| Program starts and exits | Name the agent and failed step. Offer **Check command** and safe details. Preserve the project and arguments. |
| Package or executable changed after review | Show what changed and request a fresh review. Keep the last known working version where possible. |
| Update fails while a chat runs | The existing chat keeps its original version. Show **Retry update** or **Restore previous version** on the installation page. |
| Host disconnects during a save | Retain unsaved edits for that host. Offer **Reconnect**. Never write the change to this phone as a fallback. |
| Unknown failure | Show the task that failed, an appropriate next action and **View details**. Avoid an invented cause. |

## 8. Hiding, removing and returning

| Action | Consequence |
| --- | --- |
| Hide from New Chat | Remove from both pickers immediately. Keep the entry in Manage agents, files and history. |
| Disable an installation | Block new launches using it. Explain which entries share it and preserve existing work. |
| Remove an agent | Remove that saved configuration after a confirmation naming the agent. Explain how to find retained history and what can no longer resume. |
| Remove managed files | Show version, disk usage and dependent agents. Defer removal while files are in use. Never delete the user’s original archive, manually installed program or project. |
| Clear local transcript | Name the selected conversation and device. Leave the provider’s copy and other chats untouched. |
| Restore a configuration revision | Preview changes, retain the current copy and apply only to future launches. A missing prerequisite gets a repair action. |

**Next** · [Review current entry points, scope, migration and acceptance](REVIEW.md)
