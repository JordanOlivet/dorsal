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
- Whether to implement the real runtime or keep a bridge is the R-1.1 plan's decision, validated by the user; this skill holds what the probe found, not the decision.