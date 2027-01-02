# Agent Manager MCP

[UI overview](README.md) · [Setup skill](../../../agy_ide_bridge/pkg/acp/antigem-agent-manager/SKILL.md) · [App guide](../../../app/src/main/guide/app.md#set-up-an-acp-agent-with-ai)

**Scope** · Local ARM64 Android using AntiGem’s Termux host, including setup inside its Ubuntu PRoot container. The assistant that receives the tools and the agent being installed are different roles. The phone user makes the decisions. A user can enable the preset for Codex and ask it to install Cursor before a Cursor session exists.

## What the user does

1. Enable **Agent Manager** on the existing assistant’s MCP page and start a fresh chat. The app supplies the endpoint, authorization header and built-in skill.
2. Ask for an installation or repair in plain language. A supported catalog entry also offers **Set up with AI**. A failed setup can offer **Fix with AI**. Selecting an assistant prepares an editable draft. No message is sent automatically.
3. **Chat menu → Review setup** opens a full-screen review from the chat. Back returns to chat. Package installation, first execution and managed activation have separate approval boundaries. Show the current action in place. Keep the user’s selected archive and program details out of the assistant’s report.
4. The assistant can check the result using the same preset. A successful startup does not establish that the provider is reachable or that inference works. Keep the result precise.

## Authority

| Boundary | How it works |
| --- | --- |
| Operator | The Android controller uses the existing private authenticated bridge channel. Only this channel supplies active grant fingerprints and returns results. |
| Assistant | Each enablement creates a fresh random bearer credential for this preset in the selected client’s MCP configuration. Android stores a fingerprint with the original endpoint. The client must protect the saved header. Possession identifies a preset, never an individual person or conversation. |
| Local transport | The dedicated endpoint runs on the existing full loopback bridge. No new listener. No URL keys, remote forwarding, browser origins, or reuse of the generic Android phone-tools key. The existing ACP session MCP endpoint stays separate. |
| Lease | The controller renews the in-memory list during long polling. The bridge expires its copy after 35 seconds without renewal. Android rechecks current endpoint, enabled client and fingerprint before handling requests and continuing work. Turning off a preset invalidates its local grant. A request that already changed files cannot be undone by revoking access. |
| Phone owner | Only the in-app review can proceed. The assistant has no approve method. A request is bound to its caller, original host, environment, target and reviewed settings. The phone owner supplies any local archive. |
| Results | The app keeps the latest per-grant result in memory. Use a ticket to avoid confusing it with newer work. A missing result after restart is unknown. Inspect before retrying. |

Keep separate the bridge operator credential, Android phone-tools key, the new per-preset key, and temporary grants for a running ACP chat. Do not forward the manager to the agents it sets up. The key is not proof of process isolation. A client or process that can read a saved client configuration could reuse its credential until revocation. The independent review is essential.

## Assistant contract

| Operation | Output and limits |
| --- | --- |
| **agent_manager_guide** | The packaged skill. Also available at `antigem://agent-manager/SKILL.md` for MCP resource clients. No external skill install. |
| **agent_manager_inspect** | Local Termux and PRoot facts, matching bundled versions, installation routes and saved agent identifiers. No program execution. |
| **agent_manager_request** | One proposed install, existing command, connection test, repaired copy or picker change. Returns a pending ticket. A second caller cannot take over another caller’s pending operation. |
| **agent_manager_status** | The invoking grant’s latest status, step, error category, saved profile ID if known and negotiated protocol when checked. No raw provider output or credentials. |

**Limits.** No general-purpose shell, arbitrary repository installer, automatic transfer of access to the new agent, permanent credentials in prompts, destructive uninstall, or approval by tool call. Unlisted programs must already be installed for the chosen environment. Repair accepts a replacement program and arguments for a custom entry. Manage other advanced settings in the existing editor. This feature is separate from the larger Settings redesign.

## Review checklist

- Exercise both resource discovery and tools-only clients. Confirm the agent receives the same skill with no header material in the result.
- Check no key, wrong key, duplicate header, wrong host, stale lease, disabled client, remote mode, cross-preset status and a change of host during review.
- Open a proposal and dismiss it without approving. Confirm no setup helper or program started. Confirm a user-denied proposal cannot be resumed through a tool call.
- Try a supported package, an already installed command, a wrong archive, interrupted setup, an unavailable Ubuntu runtime and a failed connection check. Confirm the last working agent survives.
- Check both New Chat picker layouts after a successful operation. A visibility change must leave existing chats, files and other clients untouched.

The [physical Android run](../qualification/ANDROID_CHAT_PARITY.md) covers the Codex preset, MCP access checks and named-agent setup through the chat menu. The remaining scenarios require separate evidence.
