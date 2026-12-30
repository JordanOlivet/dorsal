# Dorsal

An Android companion app for [Orca](https://github.com/stablyai/orca), the development environment that runs several coding agents (Claude Code, Codex, OpenCode…) in parallel, each in its own git worktree. Orca runs on your computer or your server; Dorsal follows and drives its agents from your phone.

> **Unofficial.** Dorsal is an independent project, not affiliated with Orca or its authors. Orca has its own official mobile app, Orca Mobile.

| Dashboard | Dark theme | Conversation | Approvals |
|---|---|---|---|
| ![The dashboard: every agent grouped by project, with its state](docs/images/dashboard.png) | ![The dashboard in the dark theme](docs/images/dashboard-dark.png) | ![A conversation waiting for an approval](docs/images/conversation.png) | ![The approvals of every project on one screen](docs/images/approvals.png) |

The screens above show the demo mode and its invented projects.

## What it does

- **One dashboard for every agent**: running, needs you, done or failed, grouped by project and filtered by state or project.
- **Answers from the phone**: the approvals and questions of every project on one screen.
- **Conversations**: Markdown, code, tool calls and diffs. A terminal agent shows its transcript and takes text; there is no terminal emulator.
- **New agents**: one agent, the same prompt on several, or one agent per project.
- **Changes**: read a worktree's diff, then discard it, commit and push it, or merge its pull request.
- **Notifications** grouped by project, with an optional background connection.
- **Demo mode**: the whole app on a simulated fleet, with no Orca host.

## Status

Dorsal is young: version 0.1.0, no release yet, so you build it yourself. It was tested against Orca 1.4.313 and 1.4.314. It speaks Orca's own remote protocol, which has no published specification and can change with any Orca release; a host with an unsupported protocol version is refused with a message.

Known gaps and planned work are in the [roadmap](docs/ROADMAP.md).

## Build and install

You need a JDK 21 or later and the Android SDK with the platform `android-37.2`. The app runs on Android 8.0 (API 26) or later.

1. Install the platform: `sdkmanager "platforms;android-37.2"`.
2. Copy `local.properties.example` to `local.properties` and set the path of your SDK, or set `ANDROID_HOME`.
3. Connect a phone with USB debugging enabled and run `./gradlew installDebug` (`.\gradlew.bat installDebug` on Windows).

## Connect it to Orca

To look around first, choose **Try the demo**: it needs no host.

1. Put the phone on the same network as the Orca host, or on the same tailnet (Tailscale). Orca's hosted relay is not supported.
2. In Orca, open **Settings → Mobile** to show the pairing QR code, or run `orca pair --mobile` on the host. Orca advertises its LAN address by default; for a tailnet, run `orca pair --mobile --address <the host's Tailscale address>`.
3. In Dorsal, choose **Pair with Orca** and scan the code, or paste the `orca://pair` link.

A paired phone can instruct agents that run commands on your computer: treat the QR code and the link as passwords. [SECURITY.md](SECURITY.md) says what is encrypted, what is not, and how to revoke a phone.

## Development

```sh
uv run tools/check.py    # the check CI runs: hygiene, build, unit tests, Android Lint
```

It needs [uv](https://docs.astral.sh/uv/). The first run needs the network, to download the test runtimes.

- [Product specification](docs/SPEC.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Orca's protocol, as Dorsal speaks it](docs/PROTOCOL.md)
- [Decisions](docs/adr/README.md)
- [Current state](docs/STATUS.md) and the [journal](docs/journal) of each piece of work

The project is written largely with Claude Code; `CLAUDE.md` and `.claude/skills/` hold its instructions.

## License

[MIT](LICENSE). Some code is ported from Orca (MIT) and TweetNaCl.js (public domain): see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
