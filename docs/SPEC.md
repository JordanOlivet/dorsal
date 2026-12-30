# Dorsal — product specification

Dorsal is an Android companion app for [Orca](https://github.com/stablyai/orca), the agent development environment that runs several coding agents (Claude Code, Codex, OpenCode…) in parallel, each in its own git worktree. Orca runs on a computer or a server; Dorsal drives and supervises its agents from a phone. The name comes from the dorsal fin by which each orca is told apart: in the app, every project has a colour and an icon that tell its agents apart at a glance.

The mission prompt (`docs/prompt-orca-android.md`) is the source of the product requirements; this file adapts them to what Orca really is (research of R-1.1, `docs/journal/2026-12-18-R-1.1.md`). Dorsal speaks Orca's own remote protocol (ADR-003, `docs/PROTOCOL.md`), as Orca's official mobile app does; it is an independent app, not affiliated with Orca's authors.

## Personas

- **The fleet pilot.** A developer who runs 4 GitHub projects with about 4 agents each on their computer, 16 agents at once, mostly Claude Code in Orca terminal tabs. Away from the desk — on the sofa, in a meeting, on the move through Tailscale — they want to know which agents need them, answer a question or a permission prompt, read what an agent did, and start new work without opening the laptop.
- **The reviewer.** The same person at the end of a run: they read the diff an agent produced on a worktree, discard it or commit and push it, and merge the linked pull request.
- **The newcomer.** Someone who installs the app before pairing anything: the demo mode shows the whole app on a realistic fleet with no server.

## The Orca model, as Dorsal shows it

| Dorsal | Orca | Notes |
|--------|------|-------|
| Instance | a paired Orca host (desktop app, `orca serve`, or a server) | several instances can be saved; one is active at a time |
| Project | a repo (`repo.list`), with its badge colour and icon | Orca's project groups are not shown in the MVP |
| Worktree | a worktree (`worktree.list`), on its branch | carries its linked pull request when there is one |
| Agent | an agent of a worktree (`agent.list`): a **chat** agent or a **terminal** agent | states: working, blocked, waiting, done |
| Conversation | a chat agent's journal (`agentSession.*`), or a terminal agent's transcript (`agent.read`) | |
| Approval | a chat agent's approval or question item, or a terminal agent in the blocked or waiting state | |
| Changes | the worktree's git status and diff (`git.status`, `git.diff`) | |

The mission listed seven agent statuses (pending, running, awaiting approval, awaiting reply, done, error, stopped). Orca reports four states; Dorsal maps them, and derives the others from what Orca reports alongside them:

- A launched agent that has not reported to Orca yet (a terminal agent has no session id until its first report) → pending.

- **working** → running.
- **blocked** and **waiting** → needs you. Orca's own doc says both mean the agent needs a person and which one appears depends on the agent; Dorsal shows "awaiting approval" when a pending approval item exists (chat agents), "awaiting reply" otherwise.
- **done** → done.
- An agent whose terminal exited with an error, or a chat turn that ended in an error → error. An agent the user interrupted → stopped. Exact sources settled by the spike (R-1.7) and recorded in `docs/PROTOCOL.md`.

## Two kinds of agents

- A **chat agent** (Orca's "Chat UI": Claude in stream-json, Codex, the ACP agents such as OpenCode) has a structured conversation: user and assistant messages, tool calls with their output, diffs, approval requests and questions. Dorsal shows it the way the Claude and ChatGPT apps show a conversation.
- A **terminal agent** (an agent CLI in a terminal tab, the default and the reference user's daily case) has a state, its last assistant message and a transcript Orca reads from the agent's own files. Dorsal shows the transcript as a conversation, read-only, and sends text to the terminal. Its permission prompts are terminal text: the "needs you" state offers quick replies (yes, no, continue) and a free field. There is no terminal emulator in the MVP.

## Screens

1. **Welcome and instances** — first launch: "Pair with Orca" (scan the QR code that Orca shows in Settings → Mobile, or paste the `orca://pair` link) and "Try the demo". Later, the list of saved instances: name, address, last connection, state; add, rename, remove, switch.
2. **Dashboard** (home) — global counters on top (running, needs you, done, error), then every agent of every project grouped by project in collapsible sections: project colour and icon, agent name and kind, state badge, branch, time since the last change, last message. Filters by state and by project.
3. **Project selector** — a sheet reachable from every screen's top bar, like the model selector of the Claude and ChatGPT apps: "All projects", pinned projects first, then the others, each with its counters.
4. **Drawer** — the agents' conversations grouped by project, then by the day of their last activity: the hour an opened conversation showed, or the agent's last change where the fleet holds none (a terminal transcript carries no hour, R-2.9); a search across all projects (agent names, titles, last messages).
5. **Project detail** — its agents, its worktrees and branches, the changes waiting for review, the recent activity; group actions: launch several agents, interrupt all its running agents (chat and terminal), see all its pending approvals; its settings (default agent and model, default base branch, notifications on or off, pinned).
6. **Conversation** — a chat agent: streamed messages, full Markdown (headings, lists, tables, links), code blocks with highlighting and a copy button, tool calls and command output in collapsible cards, a "working" indicator, approval and question cards with their options, the input bar at the bottom (send, interrupt), and restart when the agent is stopped. A terminal agent: its transcript in the same rendering, one line above it saying the transcript is read from the agent's files, which carry no timestamps, and giving the agent's last change once (R-2.9); its state, the quick replies when it needs input, a field that sends text to its terminal, and interrupt. A terminal agent does not restart (R-2.11: the launch on an existing worktree opens a second agent rather than bringing the stopped one back); when its terminal has ended and the agent has left the fleet, the conversation says the transcript is frozen and offers to open a new agent in the worktree.
7. **Approvals** — every pending approval and every agent that needs input, across projects, newest first, each answerable in place.
8. **New agent** — the project (preselected from the context), the base branch, the agent type and model (from the instance's installed agents and their models), the surface (chat or terminal, defaulting to the instance's setting), the prompt; launch one agent, the same prompt on N agents in parallel in one project, or one agent per selected project.
9. **Changes** — for a worktree: the list of changed files, the unified diff per file (additions and deletions coloured, line numbers, readable on a phone), and the actions Orca offers: discard (the whole worktree, so it asks first), commit and push, merge the linked pull request.
10. **Add project** — from a GitHub URL (Orca clones it on the host) or from a folder already on the host; rename, hide (Orca's "archive"). Removing a project is not offered: Orca does not open repo removal to mobile clients, and hiding covers the need from the phone.
11. **Settings** — the instances (pair, rename, endpoint edit, remove), the source (demo or a paired instance), notifications (per project, the background connection), the theme (system, light, dark), about.

## Behaviour

- **Pairing**: Dorsal pairs the way Orca's own mobile app does: a QR code or an `orca://pair` link, a LAN or tailnet address, end-to-end encryption with the host's pinned key (`docs/PROTOCOL.md`). A link handed over from outside the app names its host and asks before it pairs. Revoking the device in Orca cuts it off.
- **Streaming**: one connection per instance carries every subscription (agent states, the open conversation); reconnection is automatic with backoff, and the screens show the connection state.
- **Notifications**: local notifications when an agent finishes, fails or needs you, one notification group per project with a summary, so 16 agents do not flood the shade. They work while the app holds its connection; an opt-in foreground service keeps the connection while the app is in the background.
- **Offline start**: the last snapshot of each instance is cached and shown at once on launch, marked stale until the connection is back.
- **Demo mode**: default on first launch; 4 or more credible projects in different languages, 4 or more agents each, chat and terminal agents in every state, conversations with tool calls, approvals, questions and diffs, token-by-token simulated streaming. The whole app works end to end in demo mode, with no server.
- **Themes**: light and dark following the system, Material You dynamic colour where the device has it; project colours stay recognisable in both.
- **Accessibility**: content descriptions on icons and badges (a state is never told by colour alone), dynamic font sizes, contrast checked in both themes.

## Out of scope for the MVP

- **Push notifications** through Orca's cloud: Orca's push gateway sends to Orca's own app; a third-party app cannot receive them.
- **Orca's relay** (pairing through `relay.onorca.dev`): it needs an Orca Cloud account and Orca's servers; Dorsal works on a LAN or a tailnet.
- **A terminal emulator** for terminal agents: the transcript and the text input cover the supervision; full terminal rendering is a later subject.
- **Several hosts behind one instance** (Orca's SSH and environment targets): Dorsal shows the agents of the paired host.

## Bonus, once the MVP is stable

Voice dictation in the input field; attaching an image or a file to a message; a home-screen widget with the running agents and the pending approvals; a side-by-side comparison of agents launched on the same prompt; a tablet and foldable layout.
