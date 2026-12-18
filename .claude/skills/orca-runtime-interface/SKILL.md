---
name: orca-runtime-interface
description: Use when probing Orca's runtime or app protocol (6768).
category: research
---

# Probe the real Orca interface before defining a protocol

Orca exposes a real interface; do not write a custom protocol before probing it. The runtime on this machine listens on 0.0.0.0:6768 (the `orca serve` default, another port when 6768 is taken), accepts localhost, LAN and Tailscale clients, and pairs mobile clients through a pairing QR/link (`orca serve --mobile-pairing`; `orca pair` later, without a restart).

- Probe cheap first: `orca status` (runtime reachable?), then `orca --help` (the surface: hosts, environments, MCP servers, plugins, automations), then `orca agent-context --json` (machine-readable command schema, 441 commands, schema v1), then `orca serve --help` (bind, port, pairing, public-address rules).
- `--bind` accepts a literal IP, a Tailscale address or 0.0.0.0, and `--mobile-pairing` never widens a pinned `--bind`; `--pairing-address` sets the client-advertised address (reachable LAN, Tailscale, SSH-forward or reverse-proxy endpoint).
- A prior attempt of the same mission sits at `../orca-android`: byte-identical mission prompt, one squashed commit, and its own REST+SSE protocol with a Python bridge because it found no real API. Read its `REPORT.md` and `DECISIONS.md` as a baseline to compare against, not to copy.
- `../orca-server-docker` has an empty local checkout; its content lives on `origin/main`: `src/server.js`, `src/pairing.js`, ADRs (auto-pairing behind an auth proxy, no startup pairing offer) and journals documenting the runtime's pairing and WebSocket agent-tools side.
- Orca's official mobile client is public: the `stablyai/orca` repo has a `mobile/` folder (Expo / React Native, MIT repo licence) with `src/transport`, `src/pairing`, `rpc-foundation/` and `terminal-output-streaming-findings.md`. Its protocol (E2EE v2 handshake, JSON RPC, the methods Dorsal uses) is written up in `docs/PROTOCOL.md` with the source path of each fact. To read the sources, `git clone --depth 1` into the scratchpad (about 48k files, several minutes on Windows; run it in the background) and grep scoped folders only: `src/shared/remote-runtime/` (e2ee, pairing, protocol version), `src/shared/rpc-contract/` (the generated params catalog), `src/main/runtime/rpc/server/runtime-rpc-mobile-*.ts` (the mobile allowlist), `mobile/src/transport/`.
- The CLI reads agent conversations, not terminal screens: `orca agent list [--state working|blocked|waiting|done]` lists them with their `orca_session_id`, `orca agent read <id>` returns the history (it never starts the agent), `orca agent send <id>` messages a chat agent. Phone pairing: `orca pair mobile` shows the QR in Settings → Mobile, `orca pair devices` lists paired devices, `orca pair revoke <id>` revokes one.
- Every probe answer is `{id, ok, result}`, the same RPC envelope the socket carries: `orca <cmd> --json` is the cheapest way to see a result shape before coding its parser.
- The decision is ADR-003: Dorsal speaks Orca's own protocol, no bridge.