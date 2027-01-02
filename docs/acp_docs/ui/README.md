# Agent settings and New Chat

**Design proposal · Android · 2 January 2027**  
Primary walkthrough on a phone using AntiGem’s local Termux. All screen names below are proposed labels. This document describes a design, with no change to the app or its permissions.

[Phone screens](SCREENS.md) · [Journeys and exceptions](JOURNEYS.md) · [Agent Manager MCP](AGENT_MANAGER.md) · [Migration and review](REVIEW.md)

## The design in one minute

**Add an agent once. Find it by name thereafter.** Someone who added Cursor yesterday should find **Cursor** beside their other agents in Settings and in New Chat. They should never have to remember whether they added it through a registry, a local archive or a command.

| What I want to do | Where I go |
| --- | --- |
| Find an agent | **Settings → Agents → Add agent** or **New Chat → Add agent** |
| Use a command I already have | **Add agent → Add custom agent** |
| Ask an existing assistant to do it | Enable **Agent Manager** in that assistant’s MCP servers. Ask in chat, or choose **Set up with AI** on the listing. |
| Change how Cursor works | **Settings → Agents → Cursor** |
| Set up its tools | **Cursor → MCP servers**, **Skills** or **Plugins**, when supported |
| Start working | **New Chat → Cursor**. Keep typing in the normal composer. |
| Change the model for this conversation | The model control beside the composer |
| Hide Cursor from the picker | **Manage agents** or the same **Show in New Chat** setting on Cursor’s page |
| Fix a failed install | **Installations** under Manage agents, or return to the original listing |

## What changes

| Today | Proposed experience |
| --- | --- |
| The ACP page combines a catalog, profiles, visibility, display settings, history and help. | The Agents page lists individual agents. Manage agents handles visibility and unfinished setups. Display and history live with the rest of the app’s chat preferences and conversations. |
| A catalog opens in a dialog with its own navigation, then hands off to a profile editor. | Catalog, agent details, installation and configuration are real destinations in the existing full-screen Settings stack. Back retraces the visit. |
| Packaged agents pass through a general profile editor, even when startup is already configured. | The listing fills in its known launch settings. Only missing choices require input. The command editor remains available under Advanced. |
| Finishing setup still leaves the agent out of New Chat until the user finds a checkbox elsewhere. | **Show in New Chat** is visible and checked for a new interactive setup. The user can uncheck it before saving. Existing choices stay untouched. |
| Selecting a named entry opens the profile editor and its progress screens. | Selection changes the active agent in the existing empty chat. A compact inline action handles any required review. Progress never takes over the screen. |
| A long More actions dialog mixes everyday controls, requests and diagnostics. | Model and mode stay near the input. Requests appear beside the work. Secondary features have named destinations. |

## What a phone user sees

The sketches describe content and order. AntiGem supplies the real header, symbols, cards, typography, spacing and navigation.

~~~text
 ‹  Agents                         Search

    Add agent                          ›
    Manage agents                      ›
    Agent updates                      ›

    Claude Code                        ›
    Codex                              ›
    Cursor                             ›
    OpenCode                           ›

    Shared across agents
    Global context                     ›
    Environment variables              ›
    Memory                             ›
    …
~~~

~~~text
 ‹  Cursor                         Search

    Cursor
    This phone · Termux
    Installed · 2026.12.23

    Show in New Chat                  On

    Account & CLI                      ›
    Models & reasoning                 ›
    Permissions                        ›
    Instructions                       ›

    MCP servers                        ›
    Skills                             ›
    Plugins                            ›
    Commands                           ›

    Projects                           ›
    Environment variables              ›
    Advanced                           ›
~~~

The second sketch shows the layout when all four tool managers are supported. Cursor’s support for every illustrated tool has not been established. Only show supported destinations. The agent identity card holds version, location and current state. Links stay title-only.

## Three design rules

1. **A task with its own history gets a page.** Forms, lists, setup, comparisons, progress, errors and technical output use the space available. A short choice may use the existing picker. A destructive decision may use one confirmation.
2. **The user chooses the agent and project.** AntiGem resolves the compatible package and prepares known settings. A change of device, environment, project or access remains visible before it takes effect. Opening Settings or selecting an entry grants nothing.
3. **Always leave a useful next action.** A missing package offers installation, a missing folder offers a picker, a failed operation offers a correction beside the failure. Show one relevant step at a time. No success dialog, automatic navigation into a second task or instruction to hunt for a different screen.

## Boundaries

This is a redesign of discovery, setup, agent settings, picker behavior and chat controls. The existing account destination remains available. Authentication mechanics are outside this design pass. The proposal preserves the existing bridge and host boundaries. It makes no new promise about remote execution, desktop delivery, publisher downloads or provider compatibility.

**Read next** · [See the full-screen layouts and tap behavior](SCREENS.md)
