# Phone screens

[Overview](README.md) · **Screens** · [Journeys](JOURNEYS.md) · [Review](REVIEW.md)

[Agents](#1-agents) · [Add agent](#2-add-agent) · [Install](#3-listing-and-installation) · [Custom command](#4-add-custom-agent) · [Agent page](#5-one-page-per-agent) · [Tools](#6-mcp-servers-skills-and-plugins) · [Advanced](#7-advanced) · [Chat](#8-new-chat) · [Secondary pages](#9-secondary-pages)

## 1. Agents

Use the existing **Settings → Agents** directory. Keep its native agent order and shared settings. Insert **Add agent** above Manage agents. Put each enabled external agent in the same group as existing agents, respecting the user’s ordering. Drop the generic ACP row once its destinations have moved. A search for “ACP” still finds Add agent and the relevant settings.

**Manage agents** is the complete list, including hidden agents. For each added agent the checkbox controls picker visibility on this device. The same choice appears on its detail page. Keep the existing built-in agent Apply and restart behavior separate. Hiding an external agent never restarts the native server. In a separate **Hidden agents** group, title-only links open the settings of hidden entries. Do not make the checkbox double as navigation.

Unfinished work appears once in a separate **Installations** group with the agent’s name, last completed step and **Resume** or **Retry**. Show active work in place on the corresponding listing if revisited. Hide the group when empty. An incomplete setup never occupies a usable picker slot.

## 2. Add agent

~~~text
 ‹  Add agent

    [ Search agents                     ]
    [ This phone ✓ ] [ All ]   Filters

    Add custom agent                    ›
    Import configuration                ›

    Available
    Gemini CLI                          ›
    Kimi Code                           ›
    OpenCode                            ›

    Needs a file
    Cursor                              ›

    Already added
    Qwen Code                           ›
~~~

- Open directly to a searchable list. Both Settings and New Chat land here. No intermediate “setup” home. Keep the keyboard closed until search is tapped.
- **This phone** lists actionable routes for the selected phone. Separate **Available**, **Needs a file**, **Other environments** and **Already added** when each group has entries. No duplicate Cursor rows for a manual listing and a registry entry from the same verified publisher.
- **All** also shows incompatible versions, tools for other hosts and manual guides. Keep different sources distinct where identity is uncertain. Give duplicate names a meaningful disambiguator, such as **Codex (built-in)** and **Codex (ACP)**. Never merge their settings.
- Search names, publishers, aliases and packages locally. With a query, show matches first. Keep **Add custom agent** within reach below results. If nothing matches, offer **Search all agents** and carry over the query.
- **Filters** opens a page with availability, source, runtime, supported system and saved items. The toolbar menu contains **Saved agents**, **Compare**, **Catalog sources** and **Try offline example**. Keep these out of the primary path. The offline example never becomes a real provider entry.
- A saved favorite uses a bookmark action. The action is called **Bookmark**, avoiding confusion with adding an agent. Favorites and comparison selections stay on this device.

## 3. Listing and installation

The listing answers three questions in order. What will be added? Where will it run? What do I need to do next?

~~~text
 ‹  Cursor

    Cursor · 2026.12.23
    This phone · Termux

    Cursor needs its Linux ARM64 archive.
    Choose the original .tar.gz file.

    [ Choose archive                    ]
    Get the matching release

    Run in                       Termux ⌄
    Package details                     ›
    Other installation methods          ›
~~~

**One primary action based on actual state**

| What AntiGem knows | Primary action | Result on tap |
| --- | --- | --- |
| Compatible package is available | Install | Open the full-screen review for that package and target. |
| Required system tools are missing | Install required tools | Name the shared tools and affected environment before starting. Resume this listing on completion. |
| Trusted archive required | Choose archive | Open Android’s document picker. Import a private copy for this setup and check its version and integrity. Keep the original untouched. |
| Matching files already prepared | Use installed version | Reuse the installation. Skip the download and extraction screens. |
| Existing setup found | Open agent settings | Go to the existing agent. Offer **Add another configuration** separately. |
| Adapter requires a separate CLI | Set up required CLI | Show exactly what is missing and return to the adapter afterward. |
| Experimental or no compatible build | View alternatives | Explain the specific limitation. Offer an existing command or another supported environment only when available. |
| Manual listing only | View setup guide | Identify the publisher and destination. Keep **Use installed command** on the same page. |

The Cursor example is deliberately different from a normal package. Its bundled [package record](../../../scripts/acp/termux/packages.tsv) requires an exact trusted file. **Get the matching release** is available only with an established source for that release. Show the source domain, version and architecture before leaving the app. Explain the missing publisher checksum. A matching locally recorded digest establishes repeatability only. Keep the manual absolute path under **Other installation methods**. Never offer a button that bypasses a mismatch.

**Installation page.** Reuse the existing [setup operation layout](../../eta_ui_guide/08-settings/setup.md). One page changes in place. Keep the title, target and pending choice stable.

~~~text
 ‹  Install Gemini CLI

    This phone · Termux
    Installing files
    ━━━━━━━━━━━──────────

    Installation output                 ›
    Cancel installation
~~~

- **Before starting** show the exact package, destination, extra tools, applicable terms and any access consequence. Put technical metadata in **Package details**. Never infer permission from opening the listing.
- **During work** show only the current step and real progress. Use an indeterminate line when no percentage exists. No scrolling transcript by default. Output opens full screen on the same operation. Keep Cancel visible while cancellation is safe.
- **First run** present the actual program, target, project and access before execution. Use **Run connection check** if the package needs a handshake. Managed activation remains a distinct choice where required. Once complete, replace the action in place. Avoid making the user revisit a form between steps.
- **Completion** show the saved name, default project behavior and **Show in New Chat**. Offer **Open chat** and **Agent settings**. If the caller was New Chat, **Return to chat** selects the agent in the original draft. No automatic message or billable prompt.
- **Back** leaves an operation running only if the manager can retain it. In that case show it in Installations. Otherwise explain the effect and offer **Stay** or **Stop setup**. After restart, reconcile actual files before offering Resume.

## 4. Add custom agent

~~~text
 ‹  Add custom agent

    Name
    [ My agent                          ]
    Command
    [ my-agent                 Browse   ]
    Arguments
    [ acp                             × ]
    + Add argument

    Run in                       Termux ⌄
    Project             Current project ⌄
    Show in New Chat                  On

    Environment variables               ›
    Advanced                            ›

    [ Save agent                        ]
~~~

**Name, command and arguments** are the only fields to consider for a simple user-installed program. Suggest a name from the executable. Arguments may be empty. Resolve the program on the chosen host. An unknown command gets **Locate program** beside the field. Show the resolved path before first execution.

Pasting a complete command offers a visible split into program and argument tokens. Respect quoted spaces and repeated flags. If parsing is ambiguous, keep the text editable and ask for separate arguments. Do not run shell expressions. Use direct input for one argument and **Add argument** for additional items. Long lists get a full-screen reorder editor.

**Save agent** stores the configuration without running it. A saved command still needs its own launch review. A missing required value can be kept with **Save draft** and resumed in Manage agents. An empty default project is resolved when the user picks a project. A first run that needs a working directory offers **Choose project** or **Create empty folder** in context.

**Import configuration** has its own page. Select a file or paste a configuration, preview the normalized fields and any missing references, then save a private copy. An import starts hidden until reviewed. Invalid fields are highlighted in place. Never silently replace a working agent.

## 5. One page per agent

Use the [agent page layout](../../eta_ui_guide/08-settings/agents.md). The header identifies the agent. A compact record shows location, installation and the last known state. If one item blocks use, put the corrective action there once. Avoid checks, downloads or process starts caused by opening the page.

| Group | Page or control | On arrival |
| --- | --- | --- |
| Visibility | Show in New Chat | Immediate local switch. Existing conversations stay available. |
| Behavior | Account & CLI | Existing account actions, program version and installation ownership. Link to updates and repair for the selected installation. |
| Behavior | Models & reasoning | Current default, model list and dependent effort, mode or speed options the agent reports. Leave **Agent default** available. |
| Behavior | Permissions | Group files, commands, questions, tools and delegation by what the agent may request. Name the scope and when each choice takes effect. |
| Behavior | Instructions | Distinguish supported system instructions, project rules and extra context. Preview what will be included. |
| Tools | MCP servers, Skills, Plugins, Commands | Direct links for each supported manager. Reuse the same pages from Extensions → Agent tools. |
| Configuration | Projects | Current project or a fixed folder, project-specific overrides and additional folders. |
| Configuration | Environment variables | Names and origins, masked private references, add and edit pages. Show which program receives each change. |
| Configuration | Advanced | Launch command, version choices, import and export, revisions and diagnostics. |
| Management | Rename, Duplicate, Remove agent | In-card actions. Rename preserves identity. Duplicate starts as a separate draft without secrets or grants. Removal names exactly what stays. |

**Capability rule.** Hide permanently impossible features. For a known feature temporarily unavailable, keep the user’s saved choices and explain the prerequisite on arrival. When support has never been inspected, offer **Check available features** from the identity card. Explain if it will start the program. Never turn “unknown” into an empty, broken page.

**Scope rule.** A setting changed here is a future default for this agent unless clearly scoped to a project. Changing a live chat option affects only that chat. Offer **Save as default** separately. Re-read dependent options after changing the model and highlight only a choice that needs attention.

## 6. MCP servers, skills and plugins

**MCP servers** should answer “Which tools can I use with this agent?” A user should never need to discover the internal `mcp` access switch in an advanced form. Put that control here under **Allow MCP requests**. Permissions links to the same setting. Explain the difference between saving a server and authorizing a chat to use it. Show the existing quick presets directly below that switch when the selected agent and host actually support them.

~~~text
 ‹  Cursor · MCP servers

    Allow MCP requests                On

    Add server                          ›
    Use an existing server              ›

    Configured
    Documentation                       ›
    Project tools                       ›

    Active connections                  ›
~~~

| Task | Screen behavior |
| --- | --- |
| Add a server | Choose a supported preset or custom server. The form shows command and arguments for a local process, or URL and headers for a supported network transport. JSON is an advanced input. |
| Reuse a host entry | Select an existing declaration from the correct host. Show its origin, expected scope and missing secret references. Never copy another agent’s credentials implicitly. |
| Configure a server | Open a full page with the definition, selected tools, timeout where supported, credential source, last result, **Check connection** and **Save**. Checking can contact the server and is explicit. |
| Use in chat | Review the chosen tools, host, project and duration together. Offer **Allow selected tools** and **Continue without tools**. A saved choice can suggest a selection, never approve access. With no tools requested, skip the chooser. |
| Inspect or revoke | **Active connections** lists current grants, expiry and last result. Open a connection to narrow or revoke it. Server removal and ending a grant have separate consequences. |

**Skills** uses the existing native pattern where the host knows the correct folder or the agent has a supported manager. Pick **This agent** or **This project**. Search installed skills, add from a supported source, review selected items and destination, then install. Open a skill for its instructions, source, update and removal. Preserve local edits on update. An agent with no known skill installation method can still offer **Instructions**. Never label pasted instructions an installed skill.

**Plugins** appears only when there is a real manager for that agent. Separate installed items from discovery, show what an item contributes, and expose supported enable, update and remove actions. App plugins remain under Extensions. Avoid an empty marketplace or a switch with no effect.

**Commands** lists agent-provided commands and their input hints when available. Choosing one fills the composer and waits for Send. Keep app shortcuts distinct. For a name collision, show the destination before sending. Changes in the agent’s available commands update the list without losing typed arguments.

## 7. Advanced

Keep ordinary setup short without dropping expert controls. These are separate destinations.

| Page | Contents |
| --- | --- |
| Launch command | Exact executable, ordered arguments, interpreter, working directory and resolved preview. Show changed values before the next launch. |
| Protocol & compatibility | Version preference, supported features, preview opt-in, required extensions and unsupported methods. Keep package version and protocol version separate. |
| Project overrides | Additional roots, named presets, per-project configuration and one-time inputs. The effective preview names the source of each override. |
| Timeouts & limits | Supported timeouts, units, defaults and reset actions. |
| Configuration file | Full-screen editor with validation and a changes preview. Offer only for a known format or explicitly selected file. Keep the agent’s own file separate from AntiGem’s configuration. |
| Import & export | Portable copy, stripped fields, outstanding references and user-chosen destination. |
| Previous versions | Compare configuration revisions and restore as a new revision. Keep binary rollback under Agent updates. |
| Diagnostics | Connection check, last operation, safe output, compatibility details and preview before copying a report. |

## 8. New Chat

~~~text
  ☰                 New Chat                 ⋯
                   Project ⌄


             What are we building?


       Claude Code    Cursor ✓    Codex    Add agent
       Model ⌄        Mode ⌄
    ╭───────────────────────────────────────╮
    │ Write a message…                      │
    │ +                                   ↑ │
    ╰───────────────────────────────────────╯
~~~

**Selecting Cursor** closes the compact picker or updates the visible agent row, highlights Cursor by its saved identity and keeps the project, input, selection and attachments. Both selectors show the same choice. The last action reads **Add agent** to distinguish it from the attachment button. Do not add a second picker or a floating ACP window.

**While preparing** keep the input editable. A quick check completes quietly. If it takes longer, show one small progress indicator by the selected name. The old agent cannot receive a send intended for the new one. A change of selection cancels the stale preparation or ignores its late result. No queued prompt is sent automatically.

**When an action is needed** replace only the empty welcome area with the existing native agent setup prompt. Keep the picker and composer in place. The example below is the entire failure state.

~~~text
                Cursor
       The selected folder is missing.

             [ Choose folder ]
              Agent settings
~~~

**Execution review** must still be explicit when required. Selecting an agent grants no execution permission. Present the program, target, project, account scope, material access and **Start chat** inline. Give technical details a full page with an exact return. Reuse the current launch approval rules, including a fresh review for each new session where required. Never reuse a connection test as a launch grant. A changed target or program invalidates a pending review. Even after review, Send remains a user action.

**After the first message** keep the conversation bound to its agent. Choosing another agent opens a new draft with a visible destination. Existing messages, pending requests and attachments stay with the original conversation. A deliberate handoff previews any copied context.

| Frequent action | Placement |
| --- | --- |
| Change model, effort or mode | Existing composer controls, hidden when unavailable. Short value picker for a small list. Full-screen search for long lists. |
| Add a file or link | Existing attachment control. Explain unsupported formats on the affected item and keep the draft. |
| Approve a change | Inline request with agent and project. Open the full diff on a separate page. Back returns to the unresolved request. |
| Stop a response or manage queued work | Existing Stop and queue controls. Keep delivery uncertainty visible on the affected message. |
| Inspect tools or activity | Tap the relevant tool card. Long output, commands, file changes and running jobs get full-screen detail. |
| Change defaults | Chat menu → Agent settings. Return to the same conversation position and input. |
| Manage this conversation | Chat menu → Chat details. Group active tools, participants, assignments, child sessions, sharing and Close session. Omit unavailable groups. |

## 9. Secondary pages

- **Agent updates** groups packages by installation owner. A row opens version details, source, affected configurations and update or rollback actions. A user-installed command has **Locate program** and any applicable publisher instructions. Never uninstall a user-owned binary.
- **History** uses the normal drawer with an agent filter. Agent-hosted sessions have a separate **On agent** section when supported. Show a closed transcript with one **New chat** action and an explicit **Resume** only where supported. Put local removal and hidden conversations under history management.
- **Chat & navigation** owns tool-card visibility, activity details and thought display. Show the scope of each control and keep the existing lifetime of the setting. Do not accidentally make an ACP-only preference global. A small local preview can illustrate what changes.
- **Catalog sources** manages bundled, private and manual listings, import, freshness, refresh, rollback and disable. Compare up to four entries on a separate page. Keep comparison readable on phones by stacking a single property across selected agents.
- **Diagnostics** is reachable from an actual failure and from Advanced. Read-only until the user initiates a check. Show the failed task, the corrective action and optional safe details. Keep support codes out of the main chat.

**Next** · [Follow each user journey through success, interruption and recovery](JOURNEYS.md)
