# ACP chat on a physical Android phone

**2 January 2027 · OnePlus CPH2487 · 1240 × 2772 · ai.antidev · 3.0.0-beta.11, build 182**

The owner installed the debug APK. The running APK included the new Agent Manager menu hint and both offline example entries. ADB drove the app on the physical phone. No emulator, Gradle task, provider prompt, package installation or account sign-in was used in this run.

## Observed on the installed build

| Check | Result |
| --- | --- |
| Empty conversation | Native Codex and the ACP offline example both displayed “What are we building?” centered at y=1252, the compact agent picker at y=2261, the reply field at y=2446 and Send at y=2640. Neither had a permanent ACP activity row. |
| Built-in example | The v1 example opened directly, including a repeat launch. Allow once produced the local sample reply, a grouped tool step and the standard copy and read-aloud controls. The v2 Preview example opened directly and respected Deny. |
| Agent Manager | Enabled the Codex preset through Settings. An ADB-forwarded client used the resulting scoped key to call the installed bridge. Initialization, tool discovery, skill retrieval as both a resource and a tool, local inspection and a setup proposal succeeded. This exercised the MCP endpoint independently of model tool selection. |
| Access checks | Missing or invalid authorization, an unexpected host, a browser origin and a forwarded request were rejected. Turning off the preset changed a valid request from HTTP 200 to 401. |
| Setup review | Chat menu → Review setup opened a full-screen review. An existing temporary offline program inside the app’s Termux completed the reviewed test and appeared in New Chat. |
| Named agent | The compact picker opened the agent directly and preserved an unsent Codex draft. No launch editor or separate loading window appeared. The draft remained unsent until Send was tapped. |
| Model picker | The native search dropdown listed the two options from the test agent. Selecting the second changed the displayed model and retained the draft. |
| Reply rendering | A two-chunk reply rendered a heading, bold and inline code, an image from an ADB-reversed local HTTP fixture and highlighted Kotlin with fullscreen and copy controls. A table rendered in columns. An embedded HTML app responded to a tap by changing a button to 42. |
| Media and history | An image sent as an ACP content block rendered in chat. Reopening the saved conversation after stopping the test HTTP server displayed the attached image and table in the read-only transcript. |
| Cleanup | Restored the original Codex configuration with a matching file digest and the original ACP profile count. Removed the temporary program, profile, network routes and local image server. Cleared the synthetic chat transcripts from the app’s visible history. |

## Findings addressed in source after the run

1. Built-in Codex and a saved Codex entry had identical picker labels. The updated picker adds an ACP qualifier on a name collision and keeps distinct user names unchanged.
2. A directly attached PNG also displayed a redundant MIME placeholder. Valid, rendered image and audio payloads now omit that text. A media-only completed turn counts as a reply.
3. A temporary agent intentionally returning the same session ID on a repeat launch triggered a misleading profile-change message. The bridge already prevented two writers. It now reports a session conflict when a new session returns an active ID. With distinct IDs, a retry and a subsequent new launch both succeeded on the installed build.

Those follow-up edits and their regression tests have not been built or run. This observation covered the compact picker in portrait. It does not establish pixel equality for every device, the expanded picker, every provider, or live model responses.
