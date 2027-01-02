---
name: antigem-agent-manager
description: Install, register, check or repair an ACP coding agent on the user's Android phone in AntiGem Termux or Ubuntu PRoot, using the Agent Manager MCP tools.
---

# Set up an agent in AntiGem

When the user says “install this”, resolve the agent from their message, link or current context. Use agent_manager_inspect with a short query. Match the exact bundled ID and check existing profiles before proposing work. If there are several plausible targets, clarify the choice. Respect a named environment.

## Choose a route

- Prefer a compatible bundled Termux route when available. AntiGem has its own Termux prefix. A desktop Linux binary may fail on Android even on the right CPU. Use the prepared launcher and bundled runtime choices.
- For an agent that already has a saved profile, request test first when diagnosing. Use show or hide for picker visibility. An existing working profile needs no reinstall.
- For install, pass the bundled agent ID and environment termux or ubuntu. Ubuntu means the phone’s shared PRoot container. Check the specific Ubuntu package availability first. Changing environment needs a separate proposal. Never move a running chat or assume the two homes share state.
- If the result says an archive is required, explain the exact release and architecture. The user supplies a trusted archive on the phone. Never replace a missing checksum with a guess or bypass rejection.
- For an existing executable or an unlisted tool, consult its publisher's ACP instructions. Use connect with name, program, separate args and environment. The executable must already exist there. Use the exact ACP stdio invocation. Do not put an entire shell command in program. Never invent flags, run pasted installer scripts or present a catalog entry as an installed binary.
- To correct an existing custom launch command, use repair with its profile ID and corrected program and args. Preserve the original working setup. Avoid replacing managed launchers with manual commands.

## Carry the work through

Use agent_manager_request for one operation at a time. Name the target and the change in plain language. AntiGem shows a review in the app. A ticket means requested, not installed. Only the user can approve. Keep tokens, passwords, provider keys and private file contents out of tool arguments, messages and logs.

Use agent_manager_status with that ticket to read the outcome. If a reply is lost, check the latest status before proposing again. When waiting for the owner, tell them which action to review and pause. Never repeatedly resubmit a declined, expired or uncertain change.

Read the result before deciding the next step. If the program is missing, check the target and its prerequisites. If a prepared agent fails, use the specific missing dependency or startup evidence to select a different supported route. Do not repeatedly retry the same failed operation. Where no supported route exists, explain the concrete blocker and retain the current configuration.

Distinguish files installed, a saved profile, ACP initialization, a live session and an actual model reply. A connection test starts the reviewed program but sends no prompt. It cannot confirm provider access, billing, tool execution or a real answer. Report the highest confirmed result and where to open the named agent in New Chat. Never send a paid test message without explicit user intent.
