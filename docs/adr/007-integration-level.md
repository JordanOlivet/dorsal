# 007 — The integration level is born: a fake Orca server replaying recorded exchanges

Date: 2026-12-19
Status: active — supersedes 001 on the integration level only

## Context

ADR-001 placed the integration level "absent for now — no integration surface exists before the network client and the bridge (R-1.5)". R-1.7, the protocol spike, built that surface: the protocol stack pairs with Orca, passes the E2EE v2 handshake and speaks the mobile RPC over a sealed stream. What was missing was a way to run the stack against Orca's host behaviour in CI: the live spike (`DORSAL_SPIKE=1`) needs a paired Orca on the machine and is skipped in CI, while the protocol unit tests pin vectors and never drive the stack over a real socket.

The spike also showed what such a harness must catch: the frame counter's endianness bug — every counter-0 vector and every symmetric round trip passed it, and only the live host rejected it, staying silent below its close threshold. An integration level that replays exchanges recorded from the live host catches that class of bug in CI.

## Decision

- **The integration level exists**: an in-process fake Orca server (`protocol/integration/FakeOrcaServer`, a MockWebServer WebSocket upgrade) performs the host side of the v2 handshake — the desktop keypair, the ready with the cipher selection, the transcript, the session keys — authenticates the client, and replays the exchanges the live spike recorded (`app/src/test/resources/spike/exchanges.jsonl`). The test (`ProtocolIntegrationTest`) drives the whole client stack: hello, ready, the validation against the pinned key, the token and the device-key auths, the sealed RPC calls and the error path.
- It runs in CI inside `testDebugUnitTest`: no device, no window, no GPU, no live Orca, no network beyond localhost.
- **Superseded**: ADR-001's "integration level: absent" alone. Its unit level, its UI level (Robolectric) and its end-to-end absence stand.
- The recording is a fixture, not a live dependency: regenerated only by an explicit spike run, and sanitized before it is committed — user-bearing values replaced by deterministic synthetic ones (same original, same synthetic, so ids stay joinable), credentials scrubbed.

## Alternatives considered

- **A proxy recording the live exchanges at test time**: rejected — it needs a live Orca and a man-in-the-middle layer; the fixture carries the same shapes without the dependency.
- **Hand-written minimal fixtures**: rejected — the recorded exchanges are real shapes, and the parameter catalog drifts between Orca versions; hand-written fixtures freeze what nobody checks.
- **The live spike as the integration level**: rejected — it cannot run in CI, and a level that runs nowhere protects nothing.

## Consequences

The integration level runs in the same command as the unit level, and the project's `CLAUDE.md` test table says so. A fixture is only as fresh as the last live spike run: when an Orca update changes a shape, the next spike run records it and the fixture is regenerated — the diff against the recording is the drift signal.
